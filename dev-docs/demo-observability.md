# Observability Demo

## Setup

```bash
eval $(minikube docker-env)
docker build -t cicd-server:latest .
helm install cicd helm/cicd-chart/
kubectl get pods -w   # Wait for all 7 pods Running

kubectl port-forward svc/cicd-cicd-server-service 8080:8080 &
kubectl port-forward svc/cicd-grafana-service 3000:3000 &
export CICD_SERVER_URL=http://localhost:8080

./cicd run --file .pipeline/allow-failure.yaml
```

13 jobs, 4 stages, 1 allowed failure. Wait ~15s for telemetry ingestion.

---

## Metrics

```bash
curl -s http://localhost:8080/metrics | grep -E "^cicd_"
```

5 required metrics present: `cicd_pipeline_runs_total`, `cicd_pipeline_duration_seconds`, `cicd_stage_duration_seconds`, `cicd_job_duration_seconds`, `cicd_job_runs_total`.

---

## Dashboard 1: Pipeline Overview

Open http://localhost:3000 → Pipeline Overview (Last 1 hour)

- **Pipeline Runs by Status** — bar chart, 1 success
- **Pipeline Duration Over Time** — time series, ~50s
- **Recent Pipeline Runs** — table with Name, Run#, Branch, Commit, Status, Duration, trace_id
- Click `trace_id` → opens Tempo with full span hierarchy

---

## Dashboard 2: Stage & Job Breakdown

Set Pipeline = `sprint6-allowed-failure-demo`, Run No = `1`

- **Per-Stage Duration** — 4 stages with durations
- **Per-Job Duration** — 13 jobs with stage, status, duration
- **Job Status Breakdown** — pie chart: 12 success + 1 failed

---

## Dashboard 3: Logs Viewer

Set Pipeline = `sprint6-allowed-failure-demo`, Run No = `1`

- Source = `system` → server logs only
- Source = `container` → container stdout/stderr only
- Stage = `test`, Job = `coverage-report` → failed job logs

---

## Dashboard 4: Trace Explorer

Click any trace → span hierarchy: pipeline → 4 stages → 13 jobs with durations.

Root span attributes: `pipeline`, `run_no`.

---

## Report with Trace ID

```bash
./cicd report --pipeline sprint6-allowed-failure-demo --run 1
```

Output includes `traceId`. Matches trace in Grafana.

---

## Data Persistence

```bash
kubectl get pvc   # 4 PVCs Bound
kubectl delete pod $(kubectl get pods -o name | grep prometheus | head -1)
kubectl get pods -w   # Wait for new pod
```

Pipeline Overview still shows data after pod restart.

---

## Cleanup

```bash
kill %1 %2 2>/dev/null
helm uninstall cicd
kubectl delete pvc --all
```
