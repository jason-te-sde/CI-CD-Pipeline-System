# Measuring the Kubernetes job executor on DigitalOcean Kubernetes

Status: measurement protocol, committed before any cloud run. Results go in
[`RESULTS.md`](RESULTS.md) next to this file. Any change to the rules below after
this commit is added as a dated amendment at the end; the original text stays.

## Attribution

PipeCI is a CS7580 (Spring 2026) project built by a team of three developers.
I wrote the Kubernetes layer: `KubernetesJobExecutor`, the Kubernetes branch of
`RunWorker` (one workspace PVC per run), the Helm chart in `helm/`, the raw
manifests in `k8s/`, and the observability stack in `observability/`.

A pipeline run also passes through code the whole team worked on: the YAML
parser (`PipelineConfig`), the stage scheduler (`JobScheduler`), the HTTP
handlers and the data store (`DataStoreAgent`). These measurements exercise that
code only because a run goes through it. A number below is a number for the
deployed system; behaviour is attributed to the Kubernetes layer only where the
cause is shown to be in it.

## Questions

- **Q1. Job start latency.** How long from submitting a pipeline until its first
  job's pod is running, and from creating each Kubernetes Job until its pod is
  running? How does that split into PVC provisioning on DigitalOcean block
  storage, scheduling, volume attach and mount, and container start?
- **Q2. Throughput.** How many pipelines complete per minute with N concurrent
  clients, N in {1, 2, 4, 8, 16}? Where does it stop scaling, and why?
- **Q3. Node drain mid-pipeline.** What does the executor do when (D1) the node
  running a job pod is drained, and (D2) the node running the CI/CD server is
  drained? How long until the failure is reported, and what is left behind
  (Jobs, PVCs, block volumes)?

## System under test

- Code: fork `main` at `7749384`.
- Server image: `jasonte/cs7580fteam@sha256:541774e776c6e82f2d086feaf56d4db08b38a4f09d4ab568aaa79d78d3c7d942`.
  This is tag `v0.1.5`, built and pushed by the `Release Image` workflow from
  commit `e7ee7ed`. `git diff --stat v0.1.5 7749384 -- server/` is empty, so the
  image runs the server code on `main`. No new image is built or published.
- Deployment: the chart as shipped, `helm install pipeci helm/cicd-chart` in
  namespace `default` (the executor creates Jobs and PVCs in `default`), with
  one override: `server.image` pinned to the digest above. No resource requests
  or limits are added to the chart's pods or to job pods. The executor sets
  none, and the point is to measure the shipped configuration.
- Job image: `alpine:3.21@sha256:bc21487101ae47172509130ee1092cc273a831968d64b617776d1f69c81e42ab`,
  pre-pulled onto every node by a DaemonSet before measuring. Image pull time is
  therefore not part of start latency. Cold pulls are not measured.

## Environment

- **Cluster.** DigitalOcean Kubernetes in `sfo2` (`sfo3` if `sfo2` has no `c-4`
  capacity), the default Kubernetes version offered at creation, non-HA control
  plane, one node pool of 2 x `c-4` (4 dedicated vCPU, 8 GB). Tags
  `credits-2026-12` and `pipeci-doks`.
- **Recorded before any experiment** (`env.json`): each node's allocatable CPU,
  memory and attachable-volume count, Kubernetes and CSI driver versions, the
  default StorageClass and its binding mode.
- **Storage.** The cluster's default StorageClass (`do-block-storage`). The
  executor requests 100Mi; DigitalOcean's minimum volume is 1 GiB. The
  provisioned size is recorded.
- **Placement.** Before installing the chart, node B is cordoned so that every
  chart pod (server, MongoDB, observability) starts on node A; then B is
  uncordoned. Job pods are placed by the default scheduler. This keeps the
  server and its database off the node drained in D1.
- **Harness.** One pod in the cluster (`python:3.12-slim` pinned by digest,
  standard library only, code mounted from a ConfigMap). It submits pipelines
  with `POST /run` to the server's Service, and it watches pods, Jobs, PVCs,
  VolumeAttachments, nodes and events through the API server. Every timestamp
  comes from `CLOCK_MONOTONIC` inside that one pod, so no cross-machine clock
  skew enters any interval. The harness pod requests 250m CPU and 256Mi, which
  is checked against the measured allocatable. It is pinned with a
  nodeSelector away from whichever node a drain experiment drains. Its
  ServiceAccount is read-only; cordon and drain are issued from the operator's
  machine with `kubectl`.
- **Dry run.** The same harness, chart and pipelines run first on kind (one
  control plane, two workers) on a laptop. kind numbers only check the harness
  and are not reported.

## Pipelines (`bench/doks/pipelines/`)

- `linear3`: three stages with one job each (`build` -> `test` -> `package`),
  each sleeping 3 s. `build` writes a file into `/workspace`; the later jobs
  exit non-zero unless they can read it. Every successful run therefore shows
  the workspace PVC carried data from pod to pod.
- `drain`: stage 1 sleeps 120 s, stage 2 checks the file.

## Definitions (all on the harness clock)

| Name | Meaning |
| --- | --- |
| submit | harness sends the `POST /run` |
| pvc_created / pvc_bound | harness first sees the run's PVC (`workspace-run-N`) / first sees it `Bound` |
| job_created | harness first sees the Kubernetes Job |
| pod_scheduled | harness first sees the pod with a node assigned |
| attached | the VolumeAttachment for the run's volume on that node reports `attached: true` |
| pod_running | harness first sees the pod in phase `Running` |
| container_done | harness first sees the container terminated |
| job_deleted | harness sees the Job deleted |
| response | the `POST /run` response arrives |

- **Job start latency** = pod_running - job_created.
- **Pipeline start latency** = the first job's pod_running - submit. It includes
  the server's database writes, PVC provisioning and the first job's start.
- **Completion lag** = job_deleted - container_done: the executor's 500 ms
  poll, log capture and foreground deletion.
- **Pipeline duration** = response - submit. **Overhead** = duration minus the
  sum of the job pods' running time (pod_running to container_done).
- **Joining objects to runs.** A run is identified by the `Run-No` in the
  server's response. Jobs and pods are joined to it through the PVC name in
  their pod spec.
- Each distribution is reported as n, p50, p90, p95 and max (nearest rank).
  Experiments are never averaged together. Stage transitions where the next pod
  lands on the same node and on the other node are reported separately.

## Experiments

- **E1, start latency.** 30 sequential `linear3` runs, one at a time, after 2
  warm-up runs that are discarded. This gives 30 pipeline start latencies, each
  with a fresh PVC, and 90 job start latencies.
- **E2, throughput.** Closed loop: N workers each submit `linear3` back to back.
  For each N in {1, 2, 4, 8, 16}, a window W = 5 min starts when all N workers
  have sent their first request; throughput = runs completed inside the window
  / W. Then the workers stop submitting and in-flight runs finish (bounded,
  10 min). Successes, failures and failure causes (from the response messages
  and Kubernetes events) are recorded. N = 16 is above the volume attach
  capacity (DigitalOcean attaches at most 7 volumes per Droplet, and the
  chart's 4 PVCs sit on node A), so runs are expected to queue there; the point
  is to see what the executor does at that limit.
- **E3, drain.**
  - **D1, three times.** Cordon A, submit `drain` so the job pod lands on B,
    uncordon A. 10 s after pod_running, run
    `kubectl drain B --ignore-daemonsets --delete-emptydir-data --timeout=180s`.
    Measure drain start (node seen unschedulable) -> response, the run's final
    status, and whether its Job, PVC and VolumeAttachment still exist 60 s after
    the response. Then uncordon B.
  - **D2, twice.** Same steering (job pod on B), then drain A, which evicts the
    server, MongoDB and the observability pods. Measure the time until a new
    server pod is Ready, whether and how the in-flight request fails, and, 5 min
    after drain start, the run's leftover Jobs, PVCs and block volumes. Then
    submit one `linear3` run and record its result. Then restore: uncordon,
    delete leftovers by hand, and record what was deleted.
- **Between experiments**, check that no workspace PVCs or `cicd-job-*` Jobs
  remain. Any that do are recorded, then deleted before the next experiment.

## Bounded waits

Every wait has a ceiling: cluster creation 20 min; nodes Ready 10 min;
`helm install --wait` 10 min; a pod Ready 5 min; each `POST /run` 15 min;
`kubectl drain --timeout` 180 s; post-experiment drain-out 10 min; the whole
cloud session stops 4 h after the cluster is created. A wait that reaches its
ceiling is recorded as a timeout and is not silently retried.

## Stop rules

- Delete the cluster when the spend estimate passes $15 or at the 4 h stop.
- If DigitalOcean reports a Kubernetes or Block Storage incident during a run,
  record it and flag the numbers from that window.

## Cleanup and verification

`helm uninstall`, delete any remaining PVCs, and wait for their PersistentVolumes
to be gone. Delete the cluster together with its associated resources. Then
confirm through the DigitalOcean API: no cluster, no Droplets from the node
pool, no `pvc-*` volumes, and no load balancers. Creation and deletion times go
in `RESULTS.md`.

## Outputs

`bench/doks/results/<experiment>/` holds `events.jsonl` (raw watch events),
`submits.jsonl` (one line per request), and `summary.json` produced by
`harness/analyze.py` from those raw files; `env.json` sits at the top of
`results/`. `RESULTS.md` holds the tables.

## What these numbers will not support

- Build performance: the jobs sleep; nothing here says how long a compile or a
  test suite takes.
- Cold image pulls (images are pre-pulled).
- Other node sizes, cluster autoscaling, an HA control plane, other clouds.
- Anything about teammates' parts of the system.

## Done when

- This protocol is committed before the first cloud run, and `RESULTS.md`
  records the commit.
- Every experiment has raw files and a summary generated from them.
- The cluster, its volumes and any load balancer are deleted and the deletion is
  checked through the API.
- The results are merged into the fork's `main` by pull request.

## Amendment 1 (2026-12-12, after the kind dry run, before any cloud run)

The dry run ran E1 (4 runs), E2 (N = 1 and 4, 60 s windows), D1 and D2 once
each on kind. Changes:

- **Endpoint.** The server's run endpoint is `POST /api/pipelines/run`; "`POST
  /run`" above means that path. The driver had `/run` and got HTTP 404.
- **Handoff interval added.** Pipeline overhead is now also split by
  **handoff** = the next Job's job_created minus the previous pod's
  container_done: the executor's status poll, log capture, delete call and the
  next stage's setup. Measuring from the previous Job's removal gave negative
  values, because foreground deletion finishes after the next Job is created.
  Completion lag keeps its definition above.
- **Failure causes.** The server's reply cuts the Kubernetes client's exception
  at "Message:", so a failed run's cause is taken from the server's ERROR log
  lines for the same pipeline and run number (`409 AlreadyExists`, `404
  NotFound`, PVC creation failure), falling back to the reply. The server log
  of each segment is collected before any drain can evict the server pod.
- **Job pods are found by the `job-name` label.** The executor labels the Job
  (`cicd-job`), not its pod template.

Seen on kind and expected on DOKS, not fixed here, because the protocol
measures the shipped code:

- At N = 4, two runs created Jobs in the same millisecond. Job names are
  `cicd-job-<job>-<currentTimeMillis>`, so both got the same name. The second
  create failed with 409, its cleanup deleted the first run's Job, and the
  first run then failed with 404. One collision failed two pipelines.
- In D2 the in-flight request ended with the connection closed, and the run's
  Job and workspace PVC were still there 5 min after the drain started.

## Amendment 2 (2026-12-13, during the DOKS install, before E1)

Cluster `pipeci-doks` was created 08:02:25Z (sfo2, 1.37.2-do.1, 2 × c-4);
both nodes were Ready by 08:08:10Z.

- **The chart did not come up on DigitalOcean block storage.** `helm install
  --wait` timed out after 10 min. Prometheus, Loki, Tempo and Grafana were in
  CrashLoopBackOff with `permission denied` on their data directories. Those
  images run as non-root users. The chart sets no pod `securityContext`, and a
  fresh DO volume is a root-owned ext4 filesystem. On kind the local-path
  volumes are world-writable directories, so this did not show. Crash logs are
  in `results/snapshots/install-crash-*.log`.
- **Workaround, applied at runtime and not in the chart:** `kubectl patch` set
  `securityContext.fsGroup` on the four Deployments: Prometheus 65534, Loki
  10001, Tempo 10001, Grafana 472. All four were Running at 08:19Z. The CI/CD
  server, MongoDB and the OTel collector were not touched and had been Running
  since 08:08Z. The rest of `drive.sh install` (pre-pull, harness on node A,
  uncordon node B) was then run by hand with the same commands. The chart fix
  (a configurable pod security context) is a follow-up. This protocol measures
  the executor, not the chart.
- **Attach limit is 15, not 7.** `CSINode` reports 15 attachable
  `dobs.csi.digitalocean.com` volumes per node (`results/env.json`). With the
  chart's 4 volumes on node A, the two nodes can hold 26 workspace volumes at
  once. N = 16 in E2 is therefore not expected to hit the attach limit. The
  sentence about 7 volumes per Droplet in E2 is superseded.
- kubectl on the driver machine is v1.35 against a v1.37 server, outside the
  supported skew. It is used only for get, wait, cordon, drain, cp and exec.

## Amendment 3 (2026-12-16, re-test after the executor fixes, before the second cloud run)

PR #2 (merge `2842f38`) changed the Kubernetes executor in three ways:

- Jobs use `generateName`, and a failed create no longer deletes another
  run's Job.
- Workspace PVCs are named from the pipeline, the run number and a
  server-generated suffix.
- A run's later stages get a preferred node affinity for the node that ran
  its previous stage.

This amendment defines the re-test that measures the effect of those changes.

- **System under test.** The same server image digest as before (v0.1.5).
  `server-all.jar` is built from fork `main` at `2842f38` with
  `./gradlew :server:jar` (sha256 `fecd7377…c9c38e`; a clean rebuild gives
  the same hash). `drive.sh install` with `SERVER_JAR` copies it to every
  node, checks the hash on each node, and mounts it read-only over
  `/app/app.jar`. The JRE, OS and git stay those of the v0.1.5 image. Only
  the application jar differs.
- **Install.** `drive.sh install` applies the amendment 2 `fsGroup` patch
  itself. Nothing else in the chart changes.
- **Environment.** As in the first run: DOKS `sfo2`, 2 x `c-4`, non-HA.
  Kubernetes `1.37.2-do.1` if offered, otherwise the closest offered
  version; the version is recorded either way.
- **Experiments.**
  - E1 as before: 2 warm-ups + 30 runs.
  - E2 as before: N = 1, 2, 4, 8, 16, with W = 5 min.
  - D2 once. It checks that the `linear3` run after a server-node drain
    gets its own PVC.
  - D1 is not repeated, because no change touches that path.
- **Expected if the fixes work** (stated before measuring):
  - No `409 AlreadyExists` or `404 NotFound` failures at any N.
  - At N = 8 and 16, few or no stage transitions to the other node (the
    first run had 19 of 98 and 29 of 102).
  - The successful-run rate at N = 2 and N = 16 is no lower than the
    completed-run rate (no failures).
  - E1 within run-to-run variation of the first run, because sequential
    runs had no collisions or node moves.
  - After D2, the `linear3` run succeeds.
- **Not expected to change.** The Job and PVC left after D2 (orphan cleanup
  is not part of PR #2). The DigitalOcean API 429s, which follow volume
  churn rather than the executor.
- **Waits, stops, outputs.** Bounded waits as before. Hard stop 2 h after
  the cluster is created. Spend cap $1 (about $0.5 booked). Results go to
  `results/retest/` with the same layout. Every reading taken by hand is
  saved there with its command and output as it happens. RESULTS.md gets a
  before/after section.
