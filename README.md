# CI/CD Pipeline System

A CI/CD pipeline system developed as part of the CS7580 DevOps course project.  
Supports pipeline validation, dry-run, execution, and reporting through a command-line interface, with full Kubernetes deployment and observability support.

---

## Features

- **Validate** pipeline YAML configuration
- **Dry-run** to preview job execution order
- **Run** pipelines with jobs executed as Docker containers or Kubernetes pods
- **Allow Failures** — mark non-critical jobs with `failures: true` so they don't block the pipeline
- **Observability** — metrics, structured logs, and distributed traces via Prometheus, Loki, Tempo, and Grafana
- **Kubernetes & Helm** — full deployment via Helm chart with RBAC and persistent storage

---

## High-Level Architecture

```mermaid
graph TD
    User(["User"])
    CLI["CLI Client\n(cicd)"]
    Server["Server\n:8080"]
    WorkerManager["WorkerManager\n(thread pool)"]
    RunWorker["RunWorker"]
    JobScheduler["JobScheduler\n(topological sort)"]
    DockerExec["DockerJobExecutor"]
    K8sExec["KubernetesJobExecutor"]
    MongoDB[("MongoDB\ncicd database")]
    OTELCollector["OTEL Collector\n:4317"]
    Prometheus["Prometheus\n:9090"]
    Loki["Loki\n:3100"]
    Tempo["Tempo\n:3200"]
    Grafana["Grafana\n:3000"]

    User -->|"verify / dryrun / run / report"| CLI
    CLI -->|"HTTP POST/GET"| Server
    Server --> WorkerManager
    WorkerManager --> RunWorker
    RunWorker --> JobScheduler
    JobScheduler -->|"local mode"| DockerExec
    JobScheduler -->|"k8s mode"| K8sExec
    RunWorker -->|"runs / stages / jobs"| MongoDB
    RunWorker -->|"traces + logs (OTLP)"| OTELCollector
    Server -->|"/metrics scrape"| Prometheus
    OTELCollector -->|"logs"| Loki
    OTELCollector -->|"traces"| Tempo
    Prometheus --> Grafana
    Loki --> Grafana
    Tempo --> Grafana
```

---

## System Components

### MongoDB Schema

```mermaid
erDiagram
    pipeline_runs {
        string pipeline
        int runNo
        string status
        date startTime
        date endTime
        string gitRepo
        string gitBranch
        string gitHash
        string traceId
    }
    stage_runs {
        string pipeline
        int runNo
        string stage
        string status
        date startTime
        date endTime
    }
    job_runs {
        string pipeline
        int runNo
        string stage
        string job
        string status
        date startTime
        date endTime
        string errorMessage
        boolean failures
    }
    counters {
        string id
        int seq
    }

    pipeline_runs ||--o{ stage_runs : "has"
    stage_runs ||--o{ job_runs : "has"
    pipeline_runs ||--|| counters : "seq from"
```

### Observability Data Flow

```mermaid
graph LR
    Server["Server\n(SLF4J + OTEL SDK)"]
    OTEL["OTEL Collector\n:4317 gRPC"]
    Prometheus["Prometheus\n(scrapes /metrics)"]
    Loki["Loki"]
    Tempo["Tempo"]
    Grafana["Grafana"]

    Server -->|"traces + logs\nOTLP gRPC"| OTEL
    Server -->|"metrics\n/metrics endpoint"| Prometheus
    OTEL -->|"logs"| Loki
    OTEL -->|"traces"| Tempo
    Prometheus --> Grafana
    Loki --> Grafana
    Tempo --> Grafana
```

**Metrics exposed:**

| Metric | Type | Labels |
|---|---|---|
| `cicd_pipeline_runs_total` | Counter | pipeline, status |
| `cicd_pipeline_duration_seconds` | Histogram | pipeline |
| `cicd_stage_duration_seconds` | Histogram | pipeline, stage |
| `cicd_job_duration_seconds` | Histogram | pipeline, stage, job |
| `cicd_job_runs_total` | Counter | pipeline, stage, job, status |

### Kubernetes Job Execution

```mermaid
sequenceDiagram
    participant RW as RunWorker
    participant K8s as Kubernetes API
    participant Pod as Job Pod

    RW->>K8s: Create PVC (workspace-run-N)
    loop For each job
        RW->>K8s: Create K8s Job (cicd-job-*)
        K8s->>Pod: Schedule pod with PVC mount
        Pod-->>Pod: Execute script in /workspace
        RW->>K8s: Poll job status (every 500ms)
        K8s-->>RW: Job succeeded / failed
        RW->>K8s: Capture pod logs
        RW->>K8s: Delete Job
    end
    RW->>K8s: Delete PVC
```

---

## Deployment

### Option 1: Local (Docker Compose)

```bash
# Start all services (server, MongoDB, Prometheus, Loki, Tempo, OTEL Collector, Grafana)
docker-compose up

# Build the CLI client
./gradlew :client:shadowJar --no-daemon
alias cicd='java -jar client/build/libs/client-all.jar'
```

Services available locally:
- Server: http://localhost:8080
- Grafana: http://localhost:3000 (admin / admin)

### Option 2: Kubernetes (Helm)

```bash
# Deploy with Helm using the published Docker Hub image
helm install cicd helm/cicd-chart/

# Check pods
kubectl get pods

# Port-forward to access from localhost
kubectl port-forward svc/cicd-cicd-server-service 8080:8080 &
kubectl port-forward svc/cicd-grafana-service 3000:3000 &
```

Helm deploys: server, MongoDB, Prometheus, Loki, Tempo, OTEL Collector, Grafana — all in Kubernetes with persistent storage and RBAC configured.

### Published Server Image

The server image is published to Docker Hub as:

```bash
docker pull jasonte/cs7580fteam:latest
```

Release builds are published from the GitHub release workflow and tagged with both the release tag and `latest`.

### Local Image Build

If you want to build the server image locally instead of pulling from Docker Hub:

```bash
docker build -t jasonte/cs7580fteam:local .
```

---

## CLI Usage

Build the client:
```bash
./gradlew :client:shadowJar --no-daemon
alias cicd='java -jar client/build/libs/client-all.jar'
export CICD_SERVER_URL=http://localhost:8080  # if not using default
```

### Commands

```bash
# Validate a pipeline configuration
cicd verify .pipelines/default.yaml

# Preview execution order without running
cicd dryrun .pipelines/default.yaml

# Run a pipeline (uses current directory as repo)
cicd run --name <pipeline-name>
cicd run --file path/to/pipeline.yaml --branch main --commit abc123

# Query execution history
cicd report --pipeline <name>
cicd report --pipeline <name> --run <run-no>
cicd report --pipeline <name> --run <run-no> --stage <stage>
cicd report --pipeline <name> --run <run-no> --stage <stage> --job <job>
```

---

## Pipeline Configuration

```yaml
pipeline:
  name: my-pipeline
  description: Example pipeline

stages:
  - build
  - test
  - deploy

compile:
  stage: build
  image: alpine:3.21
  script:
    - echo "compiling..."

unit-test:
  stage: test
  image: alpine:3.21
  script:
    - echo "running tests..."

coverage-report:
  stage: test
  image: alpine:3.21
  needs:
    - unit-test
  script:
    - exit 1
  failures: true   # allowed to fail — won't block the pipeline

deploy-prod:
  stage: deploy
  image: alpine:3.21
  script:
    - echo "deploying..."
```

**`failures` field:**
- `failures: true` — job failure is allowed; pipeline continues
- `failures: false` (default) — job failure stops the pipeline

---

## Example Pipelines

| File | Pipeline Name | Description |
|---|---|---|
| `.pipelines/success.yaml` | `demo-pipeline` | Clean 3-stage success |
| `.pipelines/allow-failure.yaml` | `sprint6-allowed-failure-demo` | Has an allowed-failure job |
| `.pipelines/block-failure.yaml` | `sprint6-blocking-failure-demo` | Has a blocking failure job |
| `.pipelines/test-parallel.yaml` | `test-parallel` | Parallel job execution |
| `.pipelines/normal.yaml` | `default` | Minimal single-job pipeline |

---

## Grafana Dashboards

| Dashboard | Description |
|---|---|
| Pipeline Overview | Run counts by status, duration trends, recent runs |
| Stage/Job Breakdown | Per-stage and per-job durations |
| Logs Viewer | Filterable structured logs from services and job containers |
| Trace Explorer | Full span hierarchy for a specific pipeline run |

All dashboards are provisioned as code from `observability/grafana/dashboards/`.
