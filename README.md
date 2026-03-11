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
