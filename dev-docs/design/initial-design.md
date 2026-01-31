# High Level Architecture Design
In general, there are three components:
- A CLI client for handling user logics
- A CI/CD engine for handling CI/CD logics
- Data storages for storing data

The engine and data storage can either run locally or remotely. 

The interaction between the engine and different data storage should rely on different driver implementing the same interface which supports comprehensive data manipulations.

---
![high-level-architecture](./images/high-level.svg)

---
# Component Design
## CLI
