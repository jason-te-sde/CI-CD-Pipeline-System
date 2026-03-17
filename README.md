# CI/CD Pipeline System

This repository contains a CI/CD pipeline system developed as part of the CS7580 DevOps course project.  
The system supports pipeline validation, execution, and reporting through a command-line interface.

This release represents the **Sprint 5 Beta Release**, which allows users to run pipelines locally and evaluate the system functionality.

---

# System Overview

The CI/CD system consists of the following components:

- **CLI (`cicd`)** – command-line interface used by users
- **Pipeline Engine** – validates and executes pipeline configurations
- **Database (MongoDB)** – stores pipeline run metadata and reports
- **Example pipelines** – provided for testing the system behavior

---

# Installation

## For Developers

Developers who want to build the project from source can run:

```bash
git clone https://github.com/CS7580-SEA-SP26/f-team.git
cd f-team

./gradlew :client:jar 
```
After building, the CLI can be executed using:
```bash
./cicd <command>
```
## For Non-Developers
Non-developers only need to clone the repository and start the system components.
```bash
git clone https://github.com/CS7580-SEA-SP26/f-team.git
cd f-team
chmod +x cicd
chmod +x start-system.sh
```
Start required services:
```bash
./start-system.sh
```
This script starts all required system components including MongoDB.
## Starting the System
Start system dependencies:
```bash
./cicd
```
Verify that MongoDB is running:
```bash
docker ps
```
You should see a container similar to:
```bash
mongo
```
## Verifying Installation
To verify that the system is working correctly, run:
```bash
./cicd verify .pipeline/<filename>.yaml
```
## Running a yaml file
To run a specific yaml file:
```bash
./cicd run --name <filename> --branch <branchname>  
```
## Report running history
To report a pipeline running history:
```bash
./cicd report --pipeline <pipelinename> 
```
With run number:
```bash
./cicd report --pipeline <pipelinename> --run <run number> 
```
With specific stage:
```bash
./cicd report --pipeline <pipelinename> --run <run number> --stage <stage number>
```
With specific job:
```bash
./cicd report --pipeline <pipelinename> --run <run number> --stage <stage number> --job <job name>
```
## Usage Guide (For Evaluators)

This section provides step-by-step instructions to validate and run the CI/CD system, including demonstrating both blocking failures and allowed failures.

---

### 1. Validate a Pipeline

Use the following command to validate a YAML pipeline configuration:

```bash
./cicd verify --file <pipeline.yaml>
```

Example:

```bash
./cicd verify --file .pipeline/allowed-failure.yaml
```

---

### 2. Run a Pipeline

Run a pipeline using:

```bash
./cicd run --name <pipeline-name> --branch <branch-name>
```

Example:

```bash
./cicd run --name sprint6-allowed-failure-demo --branch dev
```

---

### 3. Demonstrate Failure Behavior

#### Blocking Failure (failures: false or not specified)

* If a job fails, the stage and pipeline will fail.
* Execution will stop immediately (fail-fast).

#### Allowed Failure (failures: true)

* A job can fail without affecting the stage or pipeline status.
* The pipeline will continue executing remaining jobs and stages.

Example (from demo pipeline):

```yaml
coverage-report:
  stage: test
  script:
    - echo "Generating coverage report..."
    - exit 1
  failures: true
```

Expected behavior:

* `coverage-report` → failed
* `test` stage → success
* pipeline → success

---

### 4. Generate Reports

#### View all runs of a pipeline

```bash
./cicd report --pipeline <pipeline-name>
```

#### View a specific run

```bash
./cicd report --pipeline <pipeline-name> --run <run-no>
```

#### View jobs in a stage (recommended for Sprint 6)

```bash
./cicd report --pipeline <pipeline-name> --run <run-no> --stage <stage-name>
```

Example:

```bash
./cicd report --pipeline sprint6-allowed-failure-demo --run 1 --stage test
```

---

### 5. Understanding Report Output

Each job includes a `failures` field:

* `failures: true` → job failure is allowed (does not affect stage/pipeline)
* `failures: false` → job failure will fail the stage/pipeline

Example:

```yaml
- name: coverage-report
  status: failed
  failures: true
```

---

### Notes

* If `failures` is not specified in YAML, it defaults to `false`
* Reports always include the `failures` field for all jobs
* MongoDB must be running locally (default: mongodb://localhost:27017)
