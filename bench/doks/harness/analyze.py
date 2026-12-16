"""Turn raw harness output into the intervals defined in bench/doks/PROTOCOL.md.

Inputs are the JSON-lines files written by pipeci_bench.py: events (watch
observations) and submits (one line per POST /run). All timestamps are
CLOCK_MONOTONIC nanoseconds from the same pod, so differences are exact up to
watch delivery delay.

Usage:
  python analyze.py runs   --events E --submits S [--tag T]
  python analyze.py e1     --events E --submits S --tag T --warmup 2 [--out F]
  python analyze.py e2     --events E --submits S --window 300 [--out F]
"""

import argparse
import json
import math
import sys

NS_PER_MS = 1_000_000


def nearest_rank(values):
    """n, p50, p90, p95 and max by the nearest-rank method."""
    vals = sorted(v for v in values if v is not None)
    if not vals:
        return {"n": 0}

    def pct(p):
        return vals[max(1, math.ceil(p / 100 * len(vals))) - 1]

    return {"n": len(vals), "p50": pct(50), "p90": pct(90), "p95": pct(95), "max": vals[-1]}


def _ms(start, end):
    if start is None or end is None:
        return None
    return round((end - start) / NS_PER_MS, 1)


def _incarnations(events, kind):
    """Group one kind's events by object name; ADDED/LIST opens an incarnation, DELETED closes it."""
    by_name = {}
    for e in events:
        if e.get("kind") != kind:
            continue
        lst = by_name.setdefault(e["name"], [])
        opens = e["type"] in ("ADDED", "LIST")
        if opens or not lst or lst[-1]["deleted"] is not None:
            lst.append({"name": e["name"], "created": e["t"], "listed": e["type"] == "LIST",
                        "deleted": None, "events": []})
        cur = lst[-1]
        cur["events"].append(e)
        if e["type"] == "DELETED":
            cur["deleted"] = e["t"]
    return by_name


def _first(inc, pred):
    for e in inc["events"]:
        if e["type"] != "DELETED" and pred(e["state"]):
            return e
    return None


def _value(inc, key):
    hit = _first(inc, lambda s: s.get(key) is not None)
    return hit["state"][key] if hit else None


def _attach_times(events):
    """(pv, node) -> sorted times at which a VolumeAttachment turned attached."""
    times = {}
    last = {}
    for e in events:
        if e.get("kind") != "va":
            continue
        if e["type"] == "DELETED":
            last.pop(e["name"], None)
            continue
        st = e["state"]
        if st.get("attached") and not last.get(e["name"]):
            times.setdefault((st.get("pv"), st.get("node")), []).append(e["t"])
        last[e["name"]] = bool(st.get("attached"))
    return times


def _pod_record(pod):
    if pod is None:
        return {"pod": None, "pod_created": None, "scheduled": None, "node": None,
                "running": None, "done": None, "exit": None}
    sched = _first(pod, lambda s: s.get("node"))
    running = _first(pod, lambda s: s.get("phase") == "Running" or s.get("container") == "running")
    done = _first(pod, lambda s: (s.get("container") or "").startswith("terminated")
                  or s.get("phase") in ("Succeeded", "Failed"))
    exit_code = None
    if done and (done["state"].get("container") or "").startswith("terminated:"):
        exit_code = done["state"]["container"].split(":", 1)[1]
    return {
        "pod": pod["name"],
        "pod_created": pod["created"],
        "scheduled": sched["t"] if sched else None,
        "node": sched["state"]["node"] if sched else None,
        "running": running["t"] if running else None,
        "done": done["t"] if done else None,
        "exit": exit_code,
    }


def build_runs(events, submits, errors=None):
    """One record per submit, with its PVC and its jobs' timelines when they can be joined.

    errors: optional server_errors() output, used to name failure causes.
    """
    events = sorted(events, key=lambda e: e["t"])
    pvcs = _incarnations(events, "pvc")
    jobs = [inc for incs in _incarnations(events, "job").values() for inc in incs]
    pods = [inc for incs in _incarnations(events, "pod").values() for inc in incs]
    attaches = _attach_times(events)

    pods_by_job = {}
    for pod in pods:
        job_name = _value(pod, "job")
        if job_name:
            pods_by_job.setdefault(job_name, []).append(pod)

    runs = []
    for sub in sorted(submits, key=lambda s: s["t_submit"]):
        run = {
            "run_no": sub.get("run_no"),
            "ok": bool(sub.get("ok")),
            "tag": sub.get("tag"),
            "worker": sub.get("worker"),
            "submit": sub["t_submit"],
            "response": sub.get("t_response"),
            "error": sub.get("error"),
            "failures": sub.get("failures") or [],
            "cause": classify_failure(sub, (errors or {}).get((sub.get("pipeline"), sub.get("run_no")), ())),
            "pvc": None,
            "jobs": [],
        }
        runs.append(run)
        if run["run_no"] is None:
            continue
        end = run["response"] if run["response"] is not None else float("inf")
        # The server reports the PVC it created; servers before generated names used
        # workspace-run-<run number>, which old data still needs.
        pvc_name = sub.get("pvc") or f"workspace-run-{run['run_no']}"
        candidates = [inc for inc in pvcs.get(pvc_name, []) if run["submit"] <= inc["created"] <= end]
        if not candidates:
            continue
        pvc = candidates[0]
        bound = _first(pvc, lambda s: s.get("phase") == "Bound")
        run["pvc"] = {
            "name": pvc_name,
            "created": pvc["created"],
            "bound": bound["t"] if bound else None,
            "volume": _value(pvc, "volume"),
            "capacity": _value(pvc, "capacity"),
            "deleted": pvc["deleted"],
        }
        run_jobs = [j for j in jobs
                    if _value(j, "pvc") == pvc_name and pvc["created"] <= j["created"] <= end]
        for job in sorted(run_jobs, key=lambda j: j["created"]):
            job_pods = sorted(pods_by_job.get(job["name"], []), key=lambda p: p["created"])
            rec = {
                "label": _value(job, "label"),
                "name": job["name"],
                "created": job["created"],
                "deleted": job["deleted"],
                "failed": max((e["state"].get("failed") or 0) for e in job["events"]
                              if e["type"] != "DELETED") if job["events"] else 0,
                "pods": len(job_pods),
            }
            rec.update(_pod_record(job_pods[0] if job_pods else None))
            rec["attach"] = None
            volume = run["pvc"]["volume"]
            if volume and rec["node"]:
                limit = rec["running"] or rec["done"] or float("inf")
                times = [t for t in attaches.get((volume, rec["node"]), [])
                         if pvc["created"] <= t <= limit]
                rec["attach"] = times[-1] if times else None
            run["jobs"].append(rec)
    return runs


def run_metrics(run):
    """Intervals for one run, in milliseconds."""
    pvc = run.get("pvc") or {}
    jobs = []
    prev = None
    for job in run["jobs"]:
        if job["attach"] is None:
            wait, reused = None, None
        elif job["scheduled"] is not None and job["attach"] <= job["scheduled"]:
            wait, reused = 0, True
        else:
            wait, reused = _ms(job["scheduled"], job["attach"]), False
        jobs.append({
            "label": job["label"],
            "node": job["node"],
            "exit": job["exit"],
            "job_start_ms": _ms(job["created"], job["running"]),
            "sched_ms": _ms(job["created"], job["scheduled"]),
            "sched_to_running_ms": _ms(job["scheduled"], job["running"]),
            "attach_wait_ms": wait,
            "attach_reused": reused,
            "run_ms": _ms(job["running"], job["done"]),
            "completion_lag_ms": _ms(job["done"], job["deleted"]),
            # Handoff: previous container finished -> next Job created. Covers the executor's
            # 500 ms status poll, log capture, the delete call and the next stage's setup.
            "handoff_ms": _ms(prev["done"], job["created"]) if prev else None,
            "same_node_as_prev": (job["node"] == prev["node"]) if prev else None,
        })
        prev = job
    duration = _ms(run["submit"], run["response"])
    run_total = [j["run_ms"] for j in jobs]
    overhead = None
    if duration is not None and run_total and None not in run_total:
        overhead = round(duration - sum(run_total), 1)
    first_running = run["jobs"][0]["running"] if run["jobs"] else None
    return {
        "run_no": run["run_no"],
        "ok": run["ok"],
        "cause": run.get("cause"),
        "submit_to_pvc_ms": _ms(run["submit"], pvc.get("created")),
        "pvc_provision_ms": _ms(pvc.get("created"), pvc.get("bound")),
        "pipeline_start_ms": _ms(run["submit"], first_running),
        "duration_ms": duration,
        "overhead_ms": overhead,
        "jobs": jobs,
    }


def classify_failure(submit, errors=()):
    """Name the cause of a failed run, or None if it succeeded.

    The reply cuts the Kubernetes client's exception at "Message:", so the
    server's ERROR log lines for the same run are consulted when given.
    """
    if submit.get("ok"):
        return None
    if submit.get("error"):
        return "request-error"
    reply = " ".join(submit.get("failures") or [])
    if "Failed to create workspace PVC" in reply:
        return "pvc-create-failed"
    text = reply + " " + " ".join(errors or [])
    if "AlreadyExists" in text or "already exists" in text:
        return "job-name-conflict-409"
    if "NotFound" in text or "not found" in text:
        return "job-deleted-404"
    return "job-failed"


def server_errors(lines):
    """(pipeline, run number) -> messages of the server's ERROR log lines for that run."""
    out = {}
    for line in lines:
        try:
            rec = json.loads(line)
        except ValueError:
            continue
        if rec.get("level") != "ERROR" or not rec.get("run_no"):
            continue
        out.setdefault((rec.get("pipeline"), int(rec["run_no"])), []).append(rec.get("message", ""))
    return out


def throughput(submits, window_s):
    """Completed runs per minute inside a window that opens once every worker has submitted."""
    if not submits:
        return {"completed": 0}
    first_by_worker = {}
    for s in submits:
        w = s.get("worker")
        first_by_worker[w] = min(first_by_worker.get(w, s["t_submit"]), s["t_submit"])
    start = max(first_by_worker.values())
    end = start + int(window_s * 1e9)
    done = [s for s in submits if s.get("t_response") is not None and start <= s["t_response"] <= end]
    ok = sum(1 for s in done if s.get("ok"))
    minutes = window_s / 60
    return {
        "workers": len(first_by_worker),
        "window_s": window_s,
        "window_start_ns": start,
        "completed": len(done),
        "ok": ok,
        "failed": len(done) - ok,
        "per_min": round(len(done) / minutes, 2),
        "ok_per_min": round(ok / minutes, 2),
    }


def summarize_runs(runs, warmup=0):
    """Distributions over the successful runs after the first `warmup` runs."""
    ordered = sorted(runs, key=lambda r: r["submit"])[warmup:]
    metrics = [run_metrics(r) for r in ordered]
    used = [m for m in metrics if m["ok"]]
    all_jobs = [j for m in used for j in m["jobs"]]
    first_jobs = [m["jobs"][0] for m in used if m["jobs"]]
    later = [j for m in used for j in m["jobs"][1:]]
    causes = {}
    for m in metrics:
        if not m["ok"]:
            causes[m["cause"]] = causes.get(m["cause"], 0) + 1
    return {
        "runs_total": len(metrics),
        "runs_used": len(used),
        "failures_by_cause": causes,
        "pipeline_start_ms": nearest_rank([m["pipeline_start_ms"] for m in used]),
        "submit_to_pvc_ms": nearest_rank([m["submit_to_pvc_ms"] for m in used]),
        "pvc_provision_ms": nearest_rank([m["pvc_provision_ms"] for m in used]),
        "job_start_ms": nearest_rank([j["job_start_ms"] for j in all_jobs]),
        "job_start_first_ms": nearest_rank([j["job_start_ms"] for j in first_jobs]),
        "job_start_same_node_ms": nearest_rank([j["job_start_ms"] for j in later if j["same_node_as_prev"]]),
        "job_start_cross_node_ms": nearest_rank([j["job_start_ms"] for j in later if j["same_node_as_prev"] is False]),
        "sched_ms": nearest_rank([j["sched_ms"] for j in all_jobs]),
        "attach_wait_first_ms": nearest_rank([j["attach_wait_ms"] for j in first_jobs]),
        "attach_wait_cross_node_ms": nearest_rank([j["attach_wait_ms"] for j in later if j["same_node_as_prev"] is False]),
        "completion_lag_ms": nearest_rank([j["completion_lag_ms"] for j in all_jobs]),
        "handoff_ms": nearest_rank([j["handoff_ms"] for j in later]),
        "duration_ms": nearest_rank([m["duration_ms"] for m in used]),
        "overhead_ms": nearest_rank([m["overhead_ms"] for m in used]),
        "cross_node_transitions": sum(1 for j in later if j["same_node_as_prev"] is False),
        "same_node_transitions": sum(1 for j in later if j["same_node_as_prev"]),
    }


def _load(path):
    with open(path, encoding="utf-8") as fh:
        return [json.loads(line) for line in fh if line.strip()]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mode", choices=["runs", "e1", "e2"])
    parser.add_argument("--events", required=True)
    parser.add_argument("--submits", required=True)
    parser.add_argument("--tag")
    parser.add_argument("--warmup", type=int, default=0)
    parser.add_argument("--window", type=float, default=300.0)
    parser.add_argument("--server-log", action="append", default=[],
                        help="server log file(s) used to name failure causes")
    parser.add_argument("--out")
    args = parser.parse_args(argv)

    events = [e for e in _load(args.events) if e.get("kind") not in ("mark", "harness", "submit")]
    submits = [s for s in _load(args.submits) if s.get("kind") == "submit"]
    if args.tag:
        submits = [s for s in submits if s.get("tag") == args.tag]
    errors = {}
    for path in args.server_log:
        with open(path, encoding="utf-8") as fh:
            for key, msgs in server_errors(fh).items():
                errors.setdefault(key, []).extend(msgs)

    if args.mode == "runs":
        result = [run_metrics(r) for r in build_runs(events, submits, errors)]
    elif args.mode == "e1":
        result = summarize_runs(build_runs(events, submits, errors), warmup=args.warmup)
        result["tag"] = args.tag
    else:
        result = {}
        for tag in sorted({s.get("tag") for s in submits}, key=lambda t: (len(t or ""), t)):
            tagged = [s for s in submits if s.get("tag") == tag]
            entry = throughput(tagged, args.window)
            entry["runs"] = summarize_runs(build_runs(events, tagged, errors))
            result[tag] = entry

    text = json.dumps(result, indent=2, ensure_ascii=False)
    if args.out:
        with open(args.out, "w", encoding="utf-8") as fh:
            fh.write(text + "\n")
    print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
