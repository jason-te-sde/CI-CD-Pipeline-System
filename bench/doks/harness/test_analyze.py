"""Tests for turning raw harness events into the protocol's intervals."""

import analyze as an

MS = 1_000_000  # nanoseconds per millisecond


def ev(t_ms, kind, name, state, typ="MODIFIED"):
    return {"t": t_ms * MS, "kind": kind, "type": typ, "name": name, "state": state}


def pod_state(phase="Pending", node=None, container=None, job="j1", pvc="workspace-run-5"):
    return {"phase": phase, "node": node, "job": job, "pvc": pvc, "container": container,
            "ready": False, "deleting": False}


def two_job_run(second_node="node-b"):
    """Run 5: build on node-a, then test on second_node; timeline in ms."""
    events = [
        ev(100, "pvc", "workspace-run-5", {"phase": "Pending", "volume": None, "capacity": None, "deleting": False}, "ADDED"),
        ev(2100, "pvc", "workspace-run-5", {"phase": "Bound", "volume": "pv-5", "capacity": "1Gi", "deleting": False}),
        ev(2200, "job", "cicd-job-build-1", {"label": "build", "pvc": "workspace-run-5", "active": 0, "succeeded": 0, "failed": 0, "conditions": [], "deleting": False}, "ADDED"),
        ev(2210, "pod", "build-pod", pod_state(job="cicd-job-build-1"), "ADDED"),
        ev(2230, "pod", "build-pod", pod_state(node="node-a", job="cicd-job-build-1")),
        ev(2240, "va", "csi-a", {"pv": "pv-5", "node": "node-a", "attached": False, "deleting": False}, "ADDED"),
        ev(4240, "va", "csi-a", {"pv": "pv-5", "node": "node-a", "attached": True, "deleting": False}),
        ev(6200, "pod", "build-pod", pod_state("Running", "node-a", "running", job="cicd-job-build-1")),
        ev(9200, "pod", "build-pod", pod_state("Succeeded", "node-a", "terminated:0", job="cicd-job-build-1")),
        ev(9900, "job", "cicd-job-build-1", {}, "DELETED"),
        ev(10000, "job", "cicd-job-test-2", {"label": "test", "pvc": "workspace-run-5", "active": 0, "succeeded": 0, "failed": 0, "conditions": [], "deleting": False}, "ADDED"),
        ev(10010, "pod", "test-pod", pod_state(job="cicd-job-test-2"), "ADDED"),
        ev(10020, "pod", "test-pod", pod_state(node=second_node, job="cicd-job-test-2")),
    ]
    if second_node == "node-b":
        events += [
            ev(10030, "va", "csi-b", {"pv": "pv-5", "node": "node-b", "attached": False, "deleting": False}, "ADDED"),
            ev(15020, "va", "csi-b", {"pv": "pv-5", "node": "node-b", "attached": True, "deleting": False}),
        ]
    events += [
        ev(16020, "pod", "test-pod", pod_state("Running", second_node, "running", job="cicd-job-test-2")),
        ev(19020, "pod", "test-pod", pod_state("Succeeded", second_node, "terminated:0", job="cicd-job-test-2")),
        ev(19600, "job", "cicd-job-test-2", {}, "DELETED"),
        ev(19800, "pvc", "workspace-run-5", {}, "DELETED"),
    ]
    submit = {"kind": "submit", "tag": "e1", "worker": 0, "seq": 1, "run_no": 5, "ok": True,
              "t_submit": 0, "t_response": 20000 * MS, "failures": []}
    return events, submit


def test_nearest_rank_percentiles():
    dist = an.nearest_rank([5, 1, 4, 2, 3, 6, 7, 8, 9, 10])
    assert dist == {"n": 10, "p50": 5, "p90": 9, "p95": 10, "max": 10}


def test_nearest_rank_of_nothing_reports_zero_count():
    assert an.nearest_rank([]) == {"n": 0}


def test_build_runs_joins_jobs_and_pods_to_the_run_through_its_pvc():
    events, submit = two_job_run()
    runs = an.build_runs(events, [submit])
    assert len(runs) == 1
    run = runs[0]
    assert run["run_no"] == 5
    assert [j["label"] for j in run["jobs"]] == ["build", "test"]
    assert run["jobs"][0]["node"] == "node-a"
    assert run["jobs"][1]["node"] == "node-b"


def test_run_metrics_split_start_latency_into_its_parts():
    events, submit = two_job_run()
    m = an.run_metrics(an.build_runs(events, [submit])[0])
    assert m["submit_to_pvc_ms"] == 100
    assert m["pvc_provision_ms"] == 2000
    assert m["pipeline_start_ms"] == 6200
    build, test = m["jobs"]
    assert build["job_start_ms"] == 4000
    assert build["sched_ms"] == 30
    assert build["attach_wait_ms"] == 2010
    assert build["attach_reused"] is False
    assert build["completion_lag_ms"] == 700
    assert test["same_node_as_prev"] is False
    assert test["attach_wait_ms"] == 5000
    assert test["handoff_ms"] == 800  # build container done (9200) -> test Job created (10000)
    assert m["duration_ms"] == 20000
    assert m["overhead_ms"] == 20000 - 3000 - 3000


def test_same_node_transition_reuses_the_attachment():
    events, submit = two_job_run(second_node="node-a")
    m = an.run_metrics(an.build_runs(events, [submit])[0])
    test = m["jobs"][1]
    assert test["same_node_as_prev"] is True
    assert test["attach_reused"] is True
    assert test["attach_wait_ms"] == 0


def test_runs_with_repeated_run_numbers_use_the_pvc_created_during_the_request():
    events, submit = two_job_run()
    # An older PVC with the same name, created and deleted before this submit.
    old = [
        ev(-5000, "pvc", "workspace-run-5", {"phase": "Bound", "volume": "pv-old", "capacity": "1Gi", "deleting": False}, "ADDED"),
        ev(-4000, "pvc", "workspace-run-5", {}, "DELETED"),
    ]
    run = an.build_runs(old + events, [submit])[0]
    assert run["pvc"]["volume"] == "pv-5"


def test_failed_submit_without_run_number_is_kept_with_no_timeline():
    runs = an.build_runs([], [{"kind": "submit", "run_no": None, "ok": False, "t_submit": 0,
                               "t_response": 5 * MS, "error": "timeout", "failures": []}])
    assert runs[0]["jobs"] == []
    assert runs[0]["ok"] is False


def test_throughput_counts_completions_inside_the_window_after_all_workers_started():
    submits = [
        {"worker": 0, "t_submit": 0, "t_response": 50_000 * MS, "ok": True},
        {"worker": 1, "t_submit": 10 * MS, "t_response": 61_000 * MS, "ok": False},
        {"worker": 0, "t_submit": 50_000 * MS, "t_response": 100_000 * MS, "ok": True},
        {"worker": 1, "t_submit": 61_000 * MS, "t_response": 130_000 * MS, "ok": True},
    ]
    result = an.throughput(submits, window_s=120)
    assert result["window_start_ns"] == 10 * MS
    assert result["completed"] == 3
    assert result["ok"] == 2
    assert result["failed"] == 1
    assert result["per_min"] == 1.5
    assert result["ok_per_min"] == 1.0


def test_summarize_runs_skips_warmup_and_groups_transitions():
    events, submit = two_job_run()
    events2 = [dict(e, t=e["t"] + 100_000 * MS) for e in events]
    for e in events2:
        if e["name"] == "workspace-run-5":
            e["name"] = "workspace-run-6"
        if isinstance(e["state"], dict) and e["state"].get("pvc") == "workspace-run-5":
            e["state"] = dict(e["state"], pvc="workspace-run-6")
        e["name"] = e["name"] + ("" if e["kind"] in ("pvc",) else "-2")
        if e["kind"] == "pod" and e["state"].get("job"):
            e["state"] = dict(e["state"], job=e["state"]["job"] + "-2")
    submit2 = dict(submit, run_no=6, t_submit=100_000 * MS, t_response=120_000 * MS)
    summary = an.summarize_runs(an.build_runs(events + events2, [submit, submit2]), warmup=1)
    assert summary["runs_used"] == 1
    assert summary["pipeline_start_ms"]["n"] == 1
    assert summary["job_start_ms"]["n"] == 2
    assert summary["job_start_cross_node_ms"]["n"] == 1
    assert summary["job_start_same_node_ms"]["n"] == 0


def test_classify_failure_names_the_known_causes():
    assert an.classify_failure({"ok": True}) is None
    assert an.classify_failure({"ok": False, "error": "TimeoutError()", "failures": []}) == "request-error"
    assert an.classify_failure({"ok": False, "error": None, "failures": [
        "ERROR: Failed to create workspace PVC: Message:"]}, ["HTTP response code: 409 already exists"]) == "pvc-create-failed"
    assert an.classify_failure({"ok": False, "error": None, "failures": ["✗ test failed: exit 1"]}) == "job-failed"


def test_classify_failure_uses_server_log_errors_when_the_reply_is_truncated():
    reply = {"ok": False, "error": None, "failures": ["✗ build failed: Message:"]}
    conflict = ['Failed job: build - Message: \nHTTP response code: 409\n... "reason":"AlreadyExists"']
    gone = ['Failed job: build - Message: \nHTTP response code: 404\n... "reason":"NotFound"']
    assert an.classify_failure(reply, conflict) == "job-name-conflict-409"
    assert an.classify_failure(reply, gone) == "job-deleted-404"


def test_server_errors_groups_error_lines_by_pipeline_and_run():
    lines = [
        '{"level":"ERROR","pipeline":"doks-linear3","run_no":"11","message":"Failed job: build 409"}',
        '{"level":"INFO","pipeline":"doks-linear3","run_no":"11","message":"Creating k8s job"}',
        '{"level":"ERROR","message":"Failed to export logs"}',
        "not json",
    ]
    assert an.server_errors(lines) == {("doks-linear3", 11): ["Failed job: build 409"]}


def test_build_runs_classifies_with_the_matching_server_errors():
    submit = {"kind": "submit", "run_no": 11, "pipeline": "doks-linear3", "ok": False, "error": None,
              "t_submit": 0, "t_response": MS, "failures": ["✗ build failed: Message:"]}
    errors = {("doks-linear3", 11): ["HTTP response code: 409 AlreadyExists"],
              ("doks-drain", 11): ["HTTP response code: 404 NotFound"]}
    assert an.build_runs([], [submit], errors)[0]["cause"] == "job-name-conflict-409"


def renamed_pvc(events, name):
    """Rename run 5's workspace PVC in events, as servers with generated PVC names report it."""
    out = []
    for e in events:
        e = dict(e)
        if e["kind"] == "pvc" and e["name"] == "workspace-run-5":
            e["name"] = name
        if isinstance(e["state"], dict) and e["state"].get("pvc") == "workspace-run-5":
            e["state"] = dict(e["state"], pvc=name)
        out.append(e)
    return out


def test_runs_join_through_the_pvc_name_the_server_reported():
    events, submit = two_job_run()
    name = "workspace-doks-linear3-5-x7k2p"
    run = an.build_runs(renamed_pvc(events, name), [dict(submit, pvc=name)])[0]
    assert run["pvc"]["name"] == name
    assert run["pvc"]["volume"] == "pv-5"
    assert [j["label"] for j in run["jobs"]] == ["build", "test"]
