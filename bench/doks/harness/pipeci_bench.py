"""In-cluster measurement harness for the PipeCI Kubernetes executor.

Runs inside one pod so that every timestamp comes from the same
CLOCK_MONOTONIC. Standard library only, so it runs on a stock python image
with the code mounted from a ConfigMap.

Subcommands:
  watch   list+watch pods, Jobs, PVCs, VolumeAttachments, nodes and events;
          append one JSON line per observed state change.
  submit  POST pipelines to the server, closed loop, one JSON line per request.
  mark    append a named marker line to an events file.

See bench/doks/PROTOCOL.md for what each timestamp means.
"""

import argparse
import http.client
import json
import os
import re
import ssl
import sys
import threading
import time
import urllib.parse

SA_DIR = "/var/run/secrets/kubernetes.io/serviceaccount"
NAMESPACE = "default"

WATCHES = (
    ("pod", f"/api/v1/namespaces/{NAMESPACE}/pods"),
    ("job", f"/apis/batch/v1/namespaces/{NAMESPACE}/jobs"),
    ("pvc", f"/api/v1/namespaces/{NAMESPACE}/persistentvolumeclaims"),
    ("va", "/apis/storage.k8s.io/v1/volumeattachments"),
    ("node", "/api/v1/nodes"),
    ("event", f"/api/v1/namespaces/{NAMESPACE}/events"),
)

_RUN_NO = re.compile(r"Run-No:\s*(\d+)")
_PVC = re.compile(r"Created k8s workspace PVC:\s*(\S+)")
_PIPELINE = re.compile(r"^\s*-\s*Pipeline:\s*(\S+)\s*$", re.MULTILINE)
_FAILURE_MARKERS = ("✗", "ERROR", "Exception", "error")


# ---------------------------------------------------------------- pure helpers


def parse_run_response(text):
    """Extract run number, outcome, PVC name and failure lines from a /run reply.

    The server answers with a YAML-like list of messages once the run is over.
    """
    run = _RUN_NO.search(text or "")
    pvc = _PVC.search(text or "")
    pipeline = _PIPELINE.search(text or "")
    lines = [ln.strip() for ln in (text or "").splitlines()]
    failures = [ln for ln in lines if any(m in ln for m in _FAILURE_MARKERS)]
    return {
        "run_no": int(run.group(1)) if run else None,
        "ok": "Pipeline Completed Successfully" in (text or ""),
        "pvc": pvc.group(1) if pvc else None,
        "pipeline": pipeline.group(1) if pipeline else None,
        "failures": failures,
    }


def _claim_names(pod_spec):
    names = []
    for vol in (pod_spec or {}).get("volumes") or []:
        claim = (vol.get("persistentVolumeClaim") or {}).get("claimName")
        if claim:
            names.append(claim)
    return names


def _workspace_claim(pod_spec):
    names = _claim_names(pod_spec)
    for name in names:
        if name.startswith("workspace-"):
            return name
    return names[0] if names else None


def _container_state(status):
    statuses = (status or {}).get("containerStatuses") or []
    if not statuses:
        return None
    state = statuses[0].get("state") or {}
    if "terminated" in state:
        return f"terminated:{state['terminated'].get('exitCode')}"
    if "running" in state:
        return "running"
    if "waiting" in state:
        return f"waiting:{state['waiting'].get('reason')}"
    return None


def _condition_true(status, cond_type):
    for cond in (status or {}).get("conditions") or []:
        if cond.get("type") == cond_type:
            return cond.get("status") == "True"
    return False


def summarize(kind, obj):
    """Reduce a Kubernetes object to the fields the analysis needs."""
    meta = obj.get("metadata") or {}
    spec = obj.get("spec") or {}
    status = obj.get("status") or {}
    deleting = bool(meta.get("deletionTimestamp"))
    if kind == "pod":
        labels = meta.get("labels") or {}
        return {
            "phase": status.get("phase"),
            "node": spec.get("nodeName"),
            "job": labels.get("job-name"),
            "pvc": _workspace_claim(spec),
            "container": _container_state(status),
            "ready": _condition_true(status, "Ready"),
            "deleting": deleting,
        }
    if kind == "job":
        template_spec = ((spec.get("template") or {}).get("spec")) or {}
        conditions = [
            c.get("type")
            for c in status.get("conditions") or []
            if c.get("status") == "True"
        ]
        return {
            "label": (meta.get("labels") or {}).get("cicd-job"),
            "pvc": _workspace_claim(template_spec),
            "active": status.get("active") or 0,
            "succeeded": status.get("succeeded") or 0,
            "failed": status.get("failed") or 0,
            "conditions": conditions,
            "deleting": deleting,
        }
    if kind == "pvc":
        return {
            "phase": status.get("phase"),
            "volume": spec.get("volumeName"),
            "capacity": (status.get("capacity") or {}).get("storage"),
            "deleting": deleting,
        }
    if kind == "va":
        return {
            "pv": (spec.get("source") or {}).get("persistentVolumeName"),
            "node": spec.get("nodeName"),
            "attached": bool(status.get("attached")),
            "deleting": deleting,
        }
    if kind == "node":
        return {
            "unschedulable": bool(spec.get("unschedulable")),
            "ready": _condition_true(status, "Ready"),
        }
    if kind == "event":
        involved = obj.get("involvedObject") or {}
        return {
            "reason": obj.get("reason"),
            "message": obj.get("message"),
            "type": obj.get("type"),
            "count": obj.get("count"),
            "obj_kind": involved.get("kind"),
            "obj_name": involved.get("name"),
        }
    raise ValueError(f"unknown kind {kind!r}")


class ChangeFilter:
    """Remembers the last emitted state per object; drops repeats."""

    def __init__(self):
        self._last = {}

    def should_emit(self, kind, name, event_type, state):
        key = (kind, name)
        if event_type == "DELETED":
            self._last.pop(key, None)
            return True
        if event_type in ("ADDED", "LIST") or self._last.get(key) != state:
            self._last[key] = state
            return True
        return False


# ---------------------------------------------------------------- output


class LineSink:
    """Appends JSON lines; one os.write per line so concurrent writers do not interleave."""

    def __init__(self, path):
        self._fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o644)
        self._lock = threading.Lock()

    def write(self, record):
        record.setdefault("t", time.monotonic_ns())
        record.setdefault("wall", time.time_ns())
        data = (json.dumps(record, separators=(",", ":"), ensure_ascii=False) + "\n").encode()
        with self._lock:
            os.write(self._fd, data)


# ---------------------------------------------------------------- Kubernetes API


class KubeApi:
    """Minimal in-cluster API client: list and streaming watch."""

    def __init__(self):
        self.host = os.environ["KUBERNETES_SERVICE_HOST"]
        self.port = int(os.environ.get("KUBERNETES_SERVICE_PORT", "443"))
        self.ctx = ssl.create_default_context(cafile=f"{SA_DIR}/ca.crt")

    def _headers(self):
        with open(f"{SA_DIR}/token", encoding="utf-8") as fh:
            token = fh.read().strip()
        return {"Authorization": f"Bearer {token}", "Accept": "application/json"}

    def _conn(self, timeout):
        return http.client.HTTPSConnection(self.host, self.port, context=self.ctx, timeout=timeout)

    def list(self, path):
        conn = self._conn(30)
        try:
            conn.request("GET", path, headers=self._headers())
            resp = conn.getresponse()
            body = resp.read()
            if resp.status != 200:
                raise RuntimeError(f"LIST {path} -> HTTP {resp.status}: {body[:200]!r}")
            data = json.loads(body)
            return data.get("items") or [], data["metadata"]["resourceVersion"]
        finally:
            conn.close()

    def watch(self, path, resource_version, timeout_s):
        query = urllib.parse.urlencode(
            {
                "watch": "1",
                "resourceVersion": resource_version,
                "timeoutSeconds": str(timeout_s),
                "allowWatchBookmarks": "true",
            }
        )
        conn = self._conn(timeout_s + 30)
        try:
            conn.request("GET", f"{path}?{query}", headers=self._headers())
            resp = conn.getresponse()
            if resp.status != 200:
                raise RuntimeError(f"WATCH {path} -> HTTP {resp.status}")
            while True:
                line = resp.readline()
                if not line:
                    return
                event = json.loads(line)
                yield event.get("type"), event.get("object") or {}
        finally:
            conn.close()


def _watch_loop(api, kind, path, sink, changes, stop):
    resource_version = None
    while not stop.is_set():
        try:
            if resource_version is None:
                items, resource_version = api.list(path)
                for obj in items:
                    _observe(kind, "LIST", obj, sink, changes)
            for event_type, obj in api.watch(path, resource_version, 240):
                if event_type == "ERROR":
                    sink.write({"kind": "harness", "type": "watch-error", "name": kind, "state": obj})
                    resource_version = None
                    break
                resource_version = (obj.get("metadata") or {}).get("resourceVersion", resource_version)
                if event_type == "BOOKMARK":
                    continue
                _observe(kind, event_type, obj, sink, changes)
        except Exception as exc:  # noqa: BLE001 - record and re-list; the watch must keep running
            sink.write({"kind": "harness", "type": "watch-exception", "name": kind, "state": repr(exc)})
            resource_version = None
            stop.wait(1.0)


def _observe(kind, event_type, obj, sink, changes):
    name = (obj.get("metadata") or {}).get("name")
    state = summarize(kind, obj)
    if changes.should_emit(kind, name, event_type, state):
        sink.write({"kind": kind, "type": event_type, "name": name, "state": state})


def cmd_watch(args):
    api = KubeApi()
    sink = LineSink(args.out)
    changes = ChangeFilter()
    lock = threading.Lock()
    stop = threading.Event()
    sink.write({"kind": "harness", "type": "watch-start", "name": "watch", "state": {}})

    def run(kind, path):
        # Each watch has its own filter keyspace; the lock keeps the filter consistent.
        class Locked:
            def should_emit(self, *a):
                with lock:
                    return changes.should_emit(*a)

        _watch_loop(api, kind, path, sink, Locked(), stop)

    threads = [threading.Thread(target=run, args=w, daemon=True) for w in WATCHES]
    for th in threads:
        th.start()
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        stop.set()


# ---------------------------------------------------------------- submitting


def _post(url, body, timeout_s):
    parts = urllib.parse.urlsplit(url)
    conn = http.client.HTTPConnection(parts.hostname, parts.port or 80, timeout=timeout_s)
    try:
        conn.request("POST", parts.path or "/", body=body.encode(), headers={"Content-Type": "text/plain"})
        resp = conn.getresponse()
        return resp.status, resp.read().decode("utf-8", "replace")
    finally:
        conn.close()


def cmd_submit(args):
    with open(args.pipeline, encoding="utf-8") as fh:
        body = fh.read()
    sink = LineSink(args.out)
    barrier = threading.Barrier(args.workers)
    counter = {"next": 0}
    counter_lock = threading.Lock()
    window = {}

    def take_ticket():
        with counter_lock:
            if args.count is not None and counter["next"] >= args.count:
                return None
            counter["next"] += 1
            return counter["next"]

    def worker(worker_id):
        barrier.wait()
        window.setdefault("start", time.monotonic())
        seq = 0
        while True:
            if args.duration is not None and time.monotonic() >= window["start"] + args.duration:
                return
            ticket = take_ticket()
            if ticket is None:
                return
            seq += 1
            record = {"kind": "submit", "tag": args.tag, "worker": worker_id, "seq": seq, "ticket": ticket}
            record["t_submit"] = time.monotonic_ns()
            record["wall_submit"] = time.time_ns()
            try:
                status, text = _post(args.url, body, args.timeout)
                record.update(status=status, error=None, body_tail=text[-1500:])
                record.update(parse_run_response(text))
            except Exception as exc:  # noqa: BLE001 - a failed request is a data point
                record.update(status=None, error=repr(exc), run_no=None, ok=False, failures=[], pvc=None)
            record["t_response"] = time.monotonic_ns()
            sink.write(record)
            if args.pause:
                time.sleep(args.pause)

    threads = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(args.workers)]
    for th in threads:
        th.start()
    deadline = time.monotonic() + (args.duration or 0) + args.drain_timeout
    for th in threads:
        th.join(timeout=max(0.0, deadline - time.monotonic()))
    alive = sum(th.is_alive() for th in threads)
    sink.write({"kind": "harness", "type": "submit-end", "name": args.tag, "state": {"workers_still_running": alive}})
    print(json.dumps({"tag": args.tag, "workers_still_running": alive}))
    return 1 if alive else 0


def cmd_mark(args):
    LineSink(args.out).write({"kind": "mark", "type": "MARK", "name": args.name, "state": {}})


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_watch = sub.add_parser("watch")
    p_watch.add_argument("--out", required=True)

    p_submit = sub.add_parser("submit")
    p_submit.add_argument("--url", required=True)
    p_submit.add_argument("--pipeline", required=True)
    p_submit.add_argument("--out", required=True)
    p_submit.add_argument("--tag", required=True)
    p_submit.add_argument("--workers", type=int, default=1)
    p_submit.add_argument("--count", type=int, help="total requests across all workers")
    p_submit.add_argument("--duration", type=float, help="stop submitting after this many seconds")
    p_submit.add_argument("--timeout", type=float, default=900.0, help="per-request ceiling (s)")
    p_submit.add_argument("--drain-timeout", type=float, default=600.0, help="ceiling for in-flight requests (s)")
    p_submit.add_argument("--pause", type=float, default=0.0, help="sleep between a worker's requests (s)")

    p_mark = sub.add_parser("mark")
    p_mark.add_argument("--out", required=True)
    p_mark.add_argument("--name", required=True)

    args = parser.parse_args(argv)
    if args.cmd == "submit" and args.count is None and args.duration is None:
        parser.error("submit needs --count or --duration")
    handler = {"watch": cmd_watch, "submit": cmd_submit, "mark": cmd_mark}[args.cmd]
    return handler(args) or 0


if __name__ == "__main__":
    sys.exit(main())
