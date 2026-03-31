# Week 8 Demo Script (Codewalk + Live Verification)

Total time: ~10 min

---

## Part 1: Introduction — What we did and why (1 min)

**[Screen: GitHub Issues or sprint board]**

> This week I worked on 9 issues, split into three parts.
>
> Part 1 (Issues #95-98): We had a bug in our API design. All four endpoints — verify, dryrun, run, and report — used GET requests and sent local file paths as query parameters. For example, the client would send `GET /verify?file=/Users/me/project/.pipeline/success.yaml` to the server. This works fine when client and server are on the same machine, but when we deploy the server into Kubernetes, the container has no access to the client's local filesystem. So we migrated all endpoints to use proper RESTful methods — POST with file content in the body for verify, dryrun, and run, and path-based routing for report.
>
> Part 2 (Issues #99-102): We containerized the server with Docker, wrote Kubernetes manifests, packaged them as a Helm chart, and added an environment variable so the CLI can point to a remote server.
>
> Part 3 (Issue #107): We replaced Docker-based pipeline execution with native k8s Jobs. The server now auto-detects its environment — locally it uses Docker containers, in k8s it creates Job Pods with a shared PVC workspace. No Docker socket mounts or host directory mounts needed.
>
> Let me walk through the code changes.

---

## Part 2: Codewalk — API Migration (4 min)

### 2.1 The problem — old RequestAgent

**[Open: `client/src/main/java/fteam/cli_client/RequestAgent.java`]**
**[Scroll to: the old `requestVerifyWorker` method and `request()` method]**

> Let's start from the client side. This is `RequestAgent.java`, which handles all HTTP communication with the server.
>
> Before this week, all methods looked like `requestVerifyWorker` here — it takes a file path string, appends it as a query parameter `?file=`, and sends a GET request. The `request()` method at the bottom builds an `HttpRequest` with `.GET()`.
>
> The problem is obvious: the file path is an absolute path on *this* machine. If the server is in a Kubernetes container, that path doesn't exist there.

### 2.2 The fix — new POST methods in RequestAgent

**[Scroll to: `postVerifyWorker` and `post()` method]**

> Here's the fix. I added `postVerifyWorker` — it takes the YAML *content* as a string, not a file path. And the new `post()` method builds an `HttpRequest` with `.POST()`, sets `Content-Type: text/plain`, and puts the YAML content in the body.
>
> Same pattern for `postDryrunWorker` and `postRunWorker` — all three send file content instead of file paths.

**[Scroll to: `getReportByPath`]**

> For the report endpoint, it's different. Report doesn't send a file — it queries MongoDB for pipeline run history. So I changed it from query parameters to a RESTful path. Instead of `?pipeline=demo&run=1&stage=build`, it now builds a URL like `/api/pipelines/demo-pipeline/runs/1/build`. This is the `getReportByPath` method — it concatenates path segments.

### 2.3 Client subcommand change

**[Open: `client/src/main/java/fteam/cli_client/VerifySubcommand.java`]**
**[Point to: `Files.readString(path)` and `RequestAgent.postVerifyWorker(yamlContent)`]**

> On the client side, `VerifySubcommand` used to just pass the file path to `requestVerifyWorker`. Now it reads the file content first with `Files.readString()`, then calls `postVerifyWorker` with the content. The CLI interface itself hasn't changed — users still run `cicd verify .pipeline/success.yaml` the same way as before.

### 2.4 Server handler change

**[Open: `server/src/main/java/fteam/server/handler/VerifyHandler.java`]**

> On the server side, `VerifyHandler` now handles both GET and POST. The `handle()` method dispatches based on HTTP method.
>
> `handlePost` reads the YAML from the request body using `exchange.getRequestBody().readAllBytes()`, then calls `PipelineConfig.fromYamlString()` — this method already existed in the engine, it just wasn't being used by the handler before.
>
> `handleGet` is the old behavior — it still reads from a file path. We kept it working during the migration so nothing breaks. This is the Strangler Fig pattern — new behavior alongside old behavior, old behavior can be removed later.
>
> The same pattern was applied to `DryrunHandler` and `RunHandler`.

### 2.5 PipelineRouter — new handler for report

**[Open: `server/src/main/java/fteam/server/handler/PipelineRouter.java`]**

> For report, I created a new handler called `PipelineRouter`. Java's built-in `HttpServer` uses prefix matching for routing — you register a path prefix and it sends all matching requests to that handler. The problem is you can't register dynamic paths like `/api/pipelines/{name}/runs/{runNo}`.
>
> So `PipelineRouter` is registered at `/api/pipelines/` as a catch-all. The existing handlers at `/api/pipelines/verify`, `/api/pipelines/dryrun`, `/api/pipelines/run` have longer prefixes, so they take priority — that's how Java `HttpServer`'s longest-prefix matching works.
>
> Inside `handle()`, it strips the prefix, splits the remaining path into segments, and extracts the pipeline name, run number, stage, and job. Then it queries `DataStoreAgent` (our MongoDB wrapper) based on how many segments are present — 2 segments means "list all runs", 3 means "show one run", 4 means "show one stage", and 5 means "show one job".

**[Open: `server/src/main/java/fteam/server/ServerAgent.java`]**

> And here's where all handlers are registered. You can see the new line at the bottom — `PipelineRouter` registered at `/api/pipelines/`. The order doesn't matter because the `HttpServer` uses longest-prefix matching, not first-match.

---

## Part 3: Codewalk — Kubernetes Deployment (3 min)

### 3.1 Dockerfile

**[Open: `Dockerfile`]**

> To run the server in Kubernetes, we first need a Docker image. This Dockerfile uses a multi-stage build.
>
> The first stage uses `eclipse-temurin:21-jdk` — a full JDK image — to compile the source code. It copies the Gradle wrapper and source files, then runs `./gradlew :server:jar` to produce a fat JAR that contains all dependencies.
>
> The second stage uses `eclipse-temurin:21-jre` — just the runtime, no compiler. It copies only the built JAR from the first stage. No git, no Docker CLI — the server talks to Kubernetes API directly to create job Pods. This makes the final image much smaller and more secure.

### 3.2 Kubernetes manifests

**[Open: `k8s/` directory, show files]**

> Without Helm, we have these raw Kubernetes manifests. Let me walk through them.

**[Open: `k8s/mongo-secret.yaml`]**

> `mongo-secret.yaml` — stores MongoDB credentials. The values are base64-encoded. In Kubernetes, Secrets have restricted access compared to ConfigMaps, so we use them for sensitive data like passwords.

**[Open: `k8s/server-configmap.yaml`]**

> `server-configmap.yaml` — stores the MongoDB connection string and database name. Our `DataStoreAgent.java` reads `MONGO_URI` and `MONGO_DB` from environment variables — this ConfigMap provides those values. The key thing here is `mongo-service:27017` — that's the Kubernetes internal DNS name for the MongoDB Service. Inside the cluster, Pods can reach each other through Service names instead of IP addresses.

**[Open: `k8s/server-deployment.yaml`]**

> `server-deployment.yaml` — defines the Server Deployment, RBAC, and Service. A few things to note:
> - `serviceAccountName: cicd-server` — the server Pod uses a ServiceAccount with a Role that grants permission to create k8s Jobs, Pods, and PVCs. This is how the server creates pipeline job Pods.
> - `imagePullPolicy: Never` — tells Kubernetes to use the locally built image instead of trying to pull from Docker Hub. This is specific to Minikube development.
> - The environment variables `MONGO_URI` and `MONGO_DB` are injected from the ConfigMap.
> - No volume mounts needed — pipeline jobs run as native k8s Jobs with PVC workspace sharing, not through Docker socket.
> - The Service type is `NodePort` with port 30080, which makes the server accessible from outside the cluster.

### 3.3 Helm chart

**[Open: `helm/cicd-chart/values.yaml`]**

> Now the Helm chart. All these YAML files I just showed are templatized into `helm/cicd-chart/templates/`. The difference is that all hardcoded values — image names, passwords, ports, replica counts — are extracted into this `values.yaml` file. If you want to change the MongoDB password or switch the server image, you only change this one file.

**[Open: `helm/cicd-chart/templates/server-deployment.yaml`]**

> Here's the templatized version. Instead of hardcoded `cicd-server:latest`, it uses `{{ .Values.server.image }}`. Instead of hardcoded resource names, everything is prefixed with `{{ .Release.Name }}` — so if you `helm install production helm/cicd-chart/`, all resources get prefixed with `production-` instead of `cicd-`. This means you can deploy multiple independent instances in the same cluster without name conflicts.

### 3.4 CLI environment variable

**[Open: `client/src/main/java/fteam/cli_client/RequestAgent.java`]**
**[Point to: `BASE_URL` line]**

> One last code change — `BASE_URL` used to be hardcoded to `http://localhost:8080`. Now it reads from the `CICD_SERVER_URL` environment variable, falling back to localhost if not set. This is the bridge between the local CLI and the remote Kubernetes server — you just `export CICD_SERVER_URL=<url>` and the CLI talks to the cluster.

**[Open: `server/src/main/java/fteam/engine/KubernetesJobExecutor.java`]**

> This is the key new class. When running in k8s, instead of calling Docker directly, the server uses `KubernetesJobExecutor` to create native k8s Jobs for each pipeline step. It also manages PVCs — Persistent Volume Claims — for sharing files between jobs. For example, the `compile` job writes `build/app.sh`, and the `unit-test` job reads it. They share the same PVC mounted at `/workspace`.

**[Open: `server/src/main/java/fteam/engine/Job.java`]**
**[Point to: `executeJob()` method, the `isInCluster()` check]**

> The server auto-detects its environment. `KubernetesJobExecutor.isInCluster()` checks if the k8s ServiceAccount token file exists — it only exists inside a k8s Pod. If true, it uses k8s Jobs. If false, it falls back to the original Docker executor. So the exact same server image works locally with Docker and in k8s with native Jobs — no configuration needed.

---

## Part 4: Live Verification (3 min)

**[Switch to: Terminal, full screen]**

### 4.1 Deploy with Helm

> Now let's verify everything works. I'll deploy the system to Minikube using Helm and test all four commands.

```bash
# Confirm Minikube is running
minikube status

# Build server image inside Minikube's Docker daemon
eval $(minikube docker-env)
docker build -t cicd-server:latest .

# Deploy everything with one command
helm install cicd helm/cicd-chart/

# Verify all resources are running
kubectl get all
```

> You can see two Pods running — `cicd-cicd-server` and `cicd-mongo`. Two Services — the NodePort for external access and ClusterIP for internal MongoDB access. All managed by Helm as a single release.
>
> Notice we don't need `minikube mount` or Docker socket mounts anymore. Pipeline jobs run as native k8s Jobs — the server talks to the k8s API directly using a ServiceAccount with the right RBAC permissions.

### 4.2 Connect CLI to cluster

```bash
# Use port-forward to expose the server service to localhost
# (minikube service --url blocks on Docker driver for macOS, so we use port-forward instead)
kubectl port-forward svc/cicd-cicd-server-service 8080:8080 &
sleep 2

# Point the CLI to the forwarded port
export CICD_SERVER_URL=http://localhost:8080

# Build the CLI
./gradlew :client:jar
```

> Now the CLI is pointing to the Kubernetes cluster instead of localhost.

### 4.3 Test all four endpoints

```bash
# 1. Verify — POST YAML content to server
./cicd verify .pipeline/success.yaml
```

> Verify works — the CLI read the file locally, sent the YAML content via POST, and the server validated it. `{"valid": true}`.

```bash
# 2. Dryrun — show execution plan without running
./cicd dryrun .pipeline/success.yaml
```

> Dryrun works — shows the execution order: build stage first, then test, then deploy.

```bash
# 3. Run — actually execute the pipeline
./cicd run --name success --branch dev
```

> Run works. The server detected it's running in k8s, so it skipped the git branch check and created native k8s Jobs for each pipeline step — compile, unit-test, integration-test, deploy-prod. Each job ran in its own Pod with `alpine:3.21`, sharing a PVC workspace for file passing between stages. You can watch the job Pods being created in real time with `kubectl get pods -w` in another terminal.

```bash
# 4. Report — query run history from MongoDB
./cicd report --pipeline demo-pipeline
./cicd report --pipeline demo-pipeline --run 1
```

> Report works — notice the pipeline name is `demo-pipeline`, which is the name defined inside the YAML file, not the filename `success`. The path-based URL `/api/pipelines/demo-pipeline/runs/1` is being routed through `PipelineRouter`.

### 4.4 Demonstrate Kubernetes self-healing

```bash
# Kill the server pod
kubectl delete pod -l app=cicd-cicd-server

# Watch it recover
kubectl get pods -w
```

> I just deleted the server Pod. Watch — Kubernetes detects the desired replica count is 1 but actual is 0, so it automatically creates a new Pod. In a few seconds... it's Running again.

```bash
# Re-establish port-forward (the old one dies with the old pod)
kubectl port-forward svc/cicd-cicd-server-service 8080:8080 &
sleep 2

# Verify the server is back
./cicd verify .pipeline/success.yaml
```

> Service restored automatically. No manual intervention needed — just had to re-establish the port-forward since the old tunnel was connected to the deleted Pod.

### 4.5 Clean up with Helm

```bash
# Show the release
helm list

# One command to remove everything
helm uninstall cicd

# Confirm all resources are gone
kubectl get all
```

> One `helm uninstall` command cleaned up all Kubernetes resources — Deployments, Services, ConfigMap, Secret, and RBAC. That's the power of Helm — deploy, manage, and clean up your entire application as a single unit.

---

## Part 5: Wrap-up (15 sec)

> To summarize: this week we fixed the API to send file content instead of file paths, making the system deployable across machines. We containerized the server, wrote Kubernetes manifests, and packaged them as a Helm chart. We also replaced Docker-based job execution with native k8s Jobs — the server auto-detects its environment and uses the right executor, so the same image works both locally and in k8s. All four commands work end-to-end on Kubernetes with no host-level workarounds.