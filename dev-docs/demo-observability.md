# Observability Extension Demo

This demo demonstrates compliance with every requirement in the [Observability Extension spec](https://neu-seattle.gitlab.io/devops/sp26/web/main/project/observability.html).

## Prerequisites

- Minikube running (`minikube status`)
- Helm installed
- `./cicd` CLI built

---

## Setup

```bash
eval $(minikube docker-env)
docker build -t cicd-server:latest .
helm install cicd helm/cicd-chart/
kubectl get pods -w
# Wait for all 7 pods Running, then Ctrl+C

kubectl port-forward svc/cicd-cicd-server-service 8080:8080 &
kubectl port-forward svc/cicd-grafana-service 3000:3000 &
export CICD_SERVER_URL=http://localhost:8080
```

Run a pipeline to generate data:

```bash
./cicd run --file .pipeline/allow-failure.yaml
```

Wait ~15 seconds for telemetry ingestion.

---

## Requirement: Recommended Stack

> Teams deploy Prometheus, Loki, Tempo, OpenTelemetry Collector, and Grafana.

```bash
kubectl get pods
```

| Pod | Component | Role |
|-----|-----------|------|
| cicd-prometheus | Prometheus | Metrics collection & storage |
| cicd-loki | Loki | Log aggregation & storage |
| cicd-tempo | Tempo | Distributed tracing storage |
| cicd-otel-collector | OpenTelemetry Collector | Telemetry routing |
| cicd-grafana | Grafana | Visualization |
| cicd-cicd-server | CI/CD Server | Instrumented service |
| cicd-mongo | MongoDB | Pipeline data store |

---

## Requirement: Infrastructure — Remote Phase

> All observability components must run remotely. Data must persist across restarts.

```bash
kubectl get pvc
```

| PVC | Persists |
|-----|----------|
| cicd-prometheus-pvc | Metrics data |
| cicd-loki-pvc | Log data |
| cicd-tempo-pvc | Trace data |
| cicd-grafana-pvc | Grafana state |

Verify persistence:

```bash
kubectl delete pod $(kubectl get pods -o name | grep prometheus | head -1)
kubectl get pods -w
# Wait for new pod Running
```

Open Grafana → Pipeline Overview → **Pipeline Runs by Status** still shows data. Metrics survived pod restart.

---

## Requirement: Configuration as Code

> All configuration must be committed to the repository. Dashboards created manually through a UI do not count.

All config files are in the repo:

| File | Purpose |
|------|---------|
| `helm/cicd-chart/values.yaml` | All component images, ports, PVC sizes |
| `helm/cicd-chart/templates/prometheus-configmap.yaml` | Prometheus scrape config |
| `helm/cicd-chart/templates/otel-collector-configmap.yaml` | OTel Collector pipeline config |
| `helm/cicd-chart/templates/loki-configmap.yaml` | Loki storage & retention config |
| `helm/cicd-chart/templates/tempo-configmap.yaml` | Tempo storage config |
| `helm/cicd-chart/templates/grafana-configmap.yaml` | Datasource & dashboard provisioning |
| `helm/cicd-chart/dashboards/*.json` | 4 dashboard JSON files |

---

## Requirement: Metrics

> Each service must expose a metrics endpoint. 5 required metrics.

```bash
curl -s http://localhost:8080/metrics | grep -E "^cicd_"
```

| Metric | Type | Labels | Verify |
|--------|------|--------|--------|
| `cicd_pipeline_runs_total` | Counter | pipeline, status | `= 1` after one run |
| `cicd_pipeline_duration_seconds` | Histogram | pipeline | `_sum` shows total duration |
| `cicd_stage_duration_seconds` | Histogram | pipeline, stage | 4 stages (prepare, build, test, release) |
| `cicd_job_duration_seconds` | Histogram | pipeline, stage, job | 13 jobs with durations |
| `cicd_job_runs_total` | Counter | pipeline, stage, job, status | 12 success + 1 failed |

Also visible in Grafana → **Pipeline Overview** → Pipeline Runs by Status panel.

---

## Requirement: Structured Logs

> All services must emit structured logs with timestamp, level, service, message, and context fields.

```bash
kubectl logs deploy/cicd-cicd-server --tail=3
```

Each line is JSON with:
- `@timestamp` — ISO 8601
- `level` — INFO, WARN, ERROR
- `service` — "server"
- `message` — human-readable description
- Context: `pipeline`, `run_no`, `stage`, `job` (where applicable)

Logs are collected and queryable — open Grafana → **Logs Viewer** dashboard.

---

## Requirement: Traces

> Pipeline, stage, and job executions must each produce a span. run_no and pipeline must be span attributes on the root span.

Open Grafana → **Trace Explorer** → click any trace in the Recent Traces table.

Verify span hierarchy:

```
pipeline:sprint6-allowed-failure-demo (root span, ~50s)
├── stage:prepare
│   ├── job:fetch-source
│   ├── job:check-environment (parallel with above)
│   └── job:restore-cache
├── stage:build
│   ├── job:compile-backend
│   ├── job:compile-frontend (parallel)
│   ├── job:bundle-assets
│   └── job:package-binaries
├── stage:test
│   ├── job:unit-test
│   ├── job:integration-test
│   ├── job:coverage-report (failed, parallel)
│   └── job:security-scan
└── stage:release
    ├── job:package-release
    └── job:publish-artifacts
```

Click the root span → verify attributes include `pipeline` and `run_no`.

---

## Requirement: Pipeline Job Container Logs

> All stdout/stderr from job containers must be collected, labeled with pipeline, run_no, stage, job.

Open Grafana → **Logs Viewer**:

1. Set `Source` = `container` → only job container output (e.g. "Fetching source code...", "Compiling backend...")
2. Set `Source` = `system` → only CI/CD server logs (e.g. "Starting job", "Completed job")
3. Both visible in single view when `Source` = `.*`

Each container log entry has labels: `pipeline`, `run_no`, `stage`, `job`, `source=container`.

---

## Requirement: Dashboard 1 — Pipeline Overview

> Total runs by status, duration over time, recent runs table (name, run#, branch, commit, status, duration).

Open Grafana → **Pipeline Overview** (time range: Last 1 hour):

| Panel | What it shows |
|-------|--------------|
| Pipeline Runs by Status | Bar chart: `sprint6-allowed-failure-demo - success = 1` |
| Pipeline Duration Over Time | Time series line showing duration (~50s) |
| Recent Pipeline Runs | Table: Timestamp, Name, Run#, Branch, Commit, Status, Duration(s), trace_id |

The `trace_id` column is a clickable link — clicking it opens Tempo Explore showing the full span hierarchy for that run.

---

## Requirement: Dashboard 2 — Stage and Job Breakdown

> For a user-selected pipeline and run number: per-stage duration, per-job duration, job status breakdown.

Open Grafana → **Stage & Job Breakdown**:

1. Set `Pipeline` = `sprint6-allowed-failure-demo`, `Run No` = `1`

| Panel | What it shows |
|-------|--------------|
| Per-Stage Duration | 4 rows: prepare, build, test, release with Status and Duration(s) |
| Per-Job Duration | 13 rows: each job with Stage, Job, Status, Duration(s) |
| Job Status Breakdown | Pie chart: success (12) + failed (1) |

---

## Requirement: Dashboard 3 — Logs Viewer

> Filter by pipeline, run_no, stage, job. View system + container logs with source distinguishable.

Open Grafana → **Logs Viewer**:

| Filter | Expected result |
|--------|----------------|
| Pipeline=`sprint6-allowed-failure-demo`, Run No=`1` | All logs for this run |
| Source=`system` | Server logs only |
| Source=`container` | Container stdout/stderr only |
| Stage=`test`, Job=`coverage-report` | Failed job's logs only |

---

## Requirement: Dashboard 4 — Trace Explorer

> Show the trace for a given run_no with full span hierarchy (pipeline → stage → job).

Open Grafana → **Trace Explorer**:

- Recent Traces table lists all traces with Trace ID, Service, Name, Duration
- Click any trace → full span hierarchy displayed with durations
- Alternative: from Pipeline Overview → Recent Runs table → click `trace_id` link → opens trace directly

---

## Requirement: `report` Sub-command Changes

> `--run n` output must include trace-id at the pipeline level.

```bash
./cicd report --pipeline sprint6-allowed-failure-demo --run 1
```

Output includes `"traceId":"<hex>"`. This trace ID matches the trace visible in Grafana Trace Explorer / Pipeline Overview.

---

## Cleanup

```bash
kill %1 %2 2>/dev/null
helm uninstall cicd
kubectl delete pvc --all
```
