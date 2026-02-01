# High Level Architecture Design
In general, there are three components:
- A CLI client for handling user logics
- A CI/CD engine for handling CI/CD logics
- Data storages for storing data

The engine and data storage can either run locally or remotely. 

The interaction between the engine and different data storage should rely on different driver implementing the same interface which supports comprehensive data manipulations.

---
![high-level-architecture](./images/high-level.drawio.svg)

---
# Component Design
## *cicd* Command
cicd command handle high level options that applied to each subcommand
- verify
- dryrun
- run
- report

---
### *verify* Subcommand
A user call verify subcommand and pass a configuration file path. The verify subcommand instantiates cicd engine and calls its verifyConfig method. Inside the verifyConfig method, a PipelineConfig class is instantiated and the verify method is called to validate the given yaml configuration file.

![verify workflow](./images/verify-workflow.drawio.svg)

There are four classes involved: 
- cicd command 
- verify subcommand
- pipeline config 
- cicd engine

![verify subcommand classes](./images/verify-related-classes.drawio.svg)

An InvalidPipelineConfig Exception will be thrown if a given yaml file is not valid.

The message comes with the Exception will give detailed causes.

---