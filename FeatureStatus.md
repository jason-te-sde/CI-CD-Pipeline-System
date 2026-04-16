# Feature Status

This file summarizes the current repository-submission status of the project in a grader-facing format.

## Implemented Features

### Core pipeline features

- `verify` validates pipeline YAML files and reports validation messages
- `dryrun` renders the planned execution order without running jobs
- `run` executes jobs in dependency order
- `report` renders stored pipeline, run, stage, and job results

### Execution modes

- local job execution through Docker containers
- Kubernetes job execution through transient batch jobs

### Allow failures

- jobs can be marked with `failures: true`
- allowed-failure jobs are recorded as failed while allowing the pipeline to continue

### Observability

- Prometheus metrics exposed at `/metrics`
- structured logs routed through OpenTelemetry to Loki
- distributed traces routed through OpenTelemetry to Tempo
- Grafana dashboards provisioned as code

### Deployment

- local deployment through Docker Compose
- raw Kubernetes deployment through `k8s/`
- Helm deployment through `helm/cicd-chart/`
- published server image on Docker Hub

### Developer quality gates

- Javadoc warnings cleaned up for the main public API surface
- Google-style Checkstyle configuration added and enforced in CI
- PMD violations cleaned up and enforced in CI
- PR and main branch GitHub Actions workflows added

## Partially Implemented or In-Progress Areas

### Automated tests and coverage

- automated tests and coverage enforcement are still tracked separately under issue `#131`
- the repository contains JaCoCo configuration, but the final test/coverage target is not yet the final submission state

### Client distribution

- the server image is already published through the release workflow
- the follow-up workflow to publish `client-all.jar` as a GitHub Release asset is being added separately after the README cleanup work

## Supporting Documentation

- API documentation: [dev-docs/api/control-component-api.md](/Users/terigong/Documents/Northeastern%20University/CS7580/f-team/dev-docs/api/control-component-api.md)
- Datastore documentation: [dev-docs/design/datastore.md](/Users/terigong/Documents/Northeastern%20University/CS7580/f-team/dev-docs/design/datastore.md)
- Main usage guide: [README.md](/Users/terigong/Documents/Northeastern%20University/CS7580/f-team/README.md)
