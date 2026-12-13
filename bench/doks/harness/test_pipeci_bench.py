"""Tests for the in-cluster harness's pure helpers."""

import pipeci_bench as pb

SUCCESS_BODY = """run:
  valid: true
  messages:
    - Run-No: 7
    - Pipeline: doks-linear3
    - Created k8s workspace PVC: workspace-run-7
    - ✓ Pipeline Completed Successfully
    - Deleted k8s workspace PVC: workspace-run-7
"""

FAILED_BODY = """run:
  valid: true
  messages:
    - Run-No: 12
    - Created k8s workspace PVC: workspace-run-12
    -   ✗ build failed: Message: Conflict HTTP response code: 409
    - ✗ Pipeline FAILED
"""


def test_parse_response_reads_run_number_and_success():
    parsed = pb.parse_run_response(SUCCESS_BODY)
    assert parsed["run_no"] == 7
    assert parsed["ok"] is True
    assert parsed["pvc"] == "workspace-run-7"
    assert parsed["pipeline"] == "doks-linear3"


def test_parse_response_marks_failed_pipeline_and_keeps_failure_lines():
    parsed = pb.parse_run_response(FAILED_BODY)
    assert parsed["run_no"] == 12
    assert parsed["ok"] is False
    assert any("409" in line for line in parsed["failures"]), parsed


def test_parse_response_without_run_number_returns_none():
    parsed = pb.parse_run_response("ERROR: server error: boom")
    assert parsed["run_no"] is None
    assert parsed["ok"] is False


def _pod(phase="Pending", node=None, container_state=None, deleting=False):
    status = {"phase": phase}
    if container_state is not None:
        status["containerStatuses"] = [{"name": "job", "state": container_state}]
    meta = {
        "name": "cicd-job-build-1-abcde",
        "labels": {"job-name": "cicd-job-build-1", "cicd-job": "build"},
    }
    if deleting:
        meta["deletionTimestamp"] = "2026-12-09T00:00:00Z"
    spec = {
        "volumes": [{"name": "workspace", "persistentVolumeClaim": {"claimName": "workspace-run-3"}}]
    }
    if node:
        spec["nodeName"] = node
    return {"metadata": meta, "spec": spec, "status": status}


def test_pod_summary_links_pod_to_job_and_run_pvc():
    state = pb.summarize("pod", _pod())
    assert state["job"] == "cicd-job-build-1"
    assert state["pvc"] == "workspace-run-3"
    assert state["node"] is None
    assert state["container"] is None


def test_pod_summary_reports_running_container_and_node():
    state = pb.summarize("pod", _pod("Running", "node-a", {"running": {"startedAt": "x"}}))
    assert state["phase"] == "Running"
    assert state["node"] == "node-a"
    assert state["container"] == "running"


def test_pod_summary_reports_waiting_reason_and_exit_code():
    waiting = pb.summarize(
        "pod", _pod("Pending", "node-a", {"waiting": {"reason": "ContainerCreating"}})
    )
    assert waiting["container"] == "waiting:ContainerCreating"
    done = pb.summarize("pod", _pod("Failed", "node-a", {"terminated": {"exitCode": 137}}))
    assert done["container"] == "terminated:137"


def test_pod_summary_flags_deletion():
    assert pb.summarize("pod", _pod(deleting=True))["deleting"] is True
    assert pb.summarize("pod", _pod())["deleting"] is False


def test_job_summary_reads_counts_label_and_pvc():
    job = {
        "metadata": {"name": "cicd-job-build-1", "labels": {"cicd-job": "build"}},
        "spec": {
            "template": {
                "spec": {
                    "volumes": [
                        {"name": "workspace", "persistentVolumeClaim": {"claimName": "workspace-run-3"}}
                    ]
                }
            }
        },
        "status": {"active": 1, "conditions": [{"type": "Complete", "status": "False"}]},
    }
    state = pb.summarize("job", job)
    assert state == {
        "label": "build",
        "pvc": "workspace-run-3",
        "active": 1,
        "succeeded": 0,
        "failed": 0,
        "conditions": [],
        "deleting": False,
    }


def test_pvc_summary_reads_phase_volume_and_capacity():
    pvc = {
        "metadata": {"name": "workspace-run-3"},
        "spec": {"volumeName": "pvc-123"},
        "status": {"phase": "Bound", "capacity": {"storage": "1Gi"}},
    }
    assert pb.summarize("pvc", pvc) == {
        "phase": "Bound",
        "volume": "pvc-123",
        "capacity": "1Gi",
        "deleting": False,
    }


def test_volumeattachment_summary_reads_pv_node_and_attached():
    va = {
        "metadata": {"name": "csi-abc"},
        "spec": {"nodeName": "node-b", "source": {"persistentVolumeName": "pvc-123"}},
        "status": {"attached": True},
    }
    assert pb.summarize("va", va) == {
        "pv": "pvc-123",
        "node": "node-b",
        "attached": True,
        "deleting": False,
    }


def test_node_summary_reads_unschedulable_and_ready():
    node = {
        "metadata": {"name": "node-a"},
        "spec": {"unschedulable": True},
        "status": {"conditions": [{"type": "Ready", "status": "True"}]},
    }
    assert pb.summarize("node", node) == {"unschedulable": True, "ready": True}


def test_event_summary_keeps_reason_object_and_count():
    event = {
        "metadata": {"name": "e1"},
        "reason": "FailedAttachVolume",
        "message": "Multi-Attach error",
        "type": "Warning",
        "count": 2,
        "involvedObject": {"kind": "Pod", "name": "cicd-job-test-1-xyz"},
    }
    assert pb.summarize("event", event) == {
        "reason": "FailedAttachVolume",
        "message": "Multi-Attach error",
        "type": "Warning",
        "count": 2,
        "obj_kind": "Pod",
        "obj_name": "cicd-job-test-1-xyz",
    }


def test_change_filter_emits_only_when_state_changes():
    seen = pb.ChangeFilter()
    assert seen.should_emit("pod", "p1", "ADDED", {"phase": "Pending"}) is True
    assert seen.should_emit("pod", "p1", "MODIFIED", {"phase": "Pending"}) is False
    assert seen.should_emit("pod", "p1", "MODIFIED", {"phase": "Running"}) is True
    assert seen.should_emit("pod", "p1", "DELETED", {"phase": "Running"}) is True
    # A recreated object with the same name starts fresh.
    assert seen.should_emit("pod", "p1", "ADDED", {"phase": "Running"}) is True
