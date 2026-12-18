# Kubernetes job executor on DigitalOcean Kubernetes: results

Measured 2026-12-13 under [`PROTOCOL.md`](PROTOCOL.md). The protocol was
committed in `27d7bc6` before any cloud run. Amendment 1 (`1deebed`) followed
the kind dry run. Amendment 2 (`822478b`) was written during the DOKS install,
before E1.

Three of the problems found here were fixed in PR #2 (merge `2842f38`) and
re-measured on 2026-12-17 under amendment 3. See
[Re-test after the fixes](#re-test-after-the-fixes-2026-12-17). The sections
before it describe the code as first measured.

## Attribution

PipeCI is a CS7580 (Spring 2026) project built by a team of three developers.
These are my measurements of the part I wrote: the Kubernetes layer
(`KubernetesJobExecutor`, the Kubernetes branch of `RunWorker`, the Helm chart
in `helm/`, `k8s/` and `observability/`). A pipeline run also goes through code
the whole team worked on: the YAML parser, the stage scheduler, the HTTP
handlers and the data store. The numbers below are for the deployed system.
A behaviour is attributed to the Kubernetes layer only where the cause is shown
to be there.

## Environment and timeline

| | |
| --- | --- |
| Cluster | DOKS `sfo2`, Kubernetes v1.37.2 (`1.37.2-do.1`), non-HA control plane |
| Nodes | 2 x `c-4`; allocatable 3890m CPU and about 6.26 GiB memory each (6568236Ki / 6568228Ki); Debian 13, kernel 6.12.113, containerd 2.3.6 |
| Storage | default class `do-block-storage` (`dobs.csi.digitalocean.com`, Immediate binding, Delete); CSI plugin v4.22.0; 15 attachable volumes per node |
| Server image | `jasonte/cs7580fteam@sha256:541774e7…` (v0.1.5); the running pod's `imageID` matched (see `snapshots/teardown.txt`), and so does the `Pulled` event in `d2-1/events.jsonl` |
| Created | 08:02:25Z (API); both nodes Ready by 08:08:10Z |
| Chart up | 08:19Z, after the runtime `fsGroup` patch (amendment 2) |
| Experiments | E1 08:19:38–08:41:27Z, E2 08:41:36–09:12:57Z, D1 09:13:11–09:19:30Z, D2 09:19:46–09:31:57Z |
| Deleted | PVs gone 09:32:40Z; cluster deleted ~09:32:50Z; node Droplets gone by 09:35:10Z |
| Verified | 09:35:10Z through the DigitalOcean API: no cluster, no Droplets from the pool, no volumes, no load balancers |
| Spend | about $0.40 for the nodes, estimated from list prices: c-4 at $0.125/h, 2 nodes for ~1.55 h; the control plane is free. This leaves out the persistent volumes: the re-test's invoice showed that each volume is billed at least $0.01 however briefly it exists, so this run cost more than the estimate |
| Incidents | DigitalOcean's status page listed no incident on 2026-12-13 (checked after the run) |

The teardown times, API listings and price basis are recorded in
[`results/snapshots/teardown.txt`](results/snapshots/teardown.txt).

Full environment record: [`results/env.json`](results/env.json). Driver log:
[`results/drive.log`](results/drive.log).

## Q1. Start latency (E1)

30 sequential `linear3` runs (three 3-second jobs) after 2 discarded warm-ups.
Every run succeeded. Milliseconds, nearest-rank percentiles.

| Interval | n | p50 | p90 | p95 | max |
| --- | ---: | ---: | ---: | ---: | ---: |
| Pipeline start (submit -> first pod running) | 30 | 10970 | 11978 | 12107 | 12481 |
| Submit -> PVC created | 30 | 32 | 39 | 41 | 42 |
| PVC provisioning (created -> Bound) | 30 | 1504 | 2176 | 2285 | 3003 |
| First job start (Job created -> pod running) | 30 | 10921 | 11923 | 12042 | 12421 |
| of which volume attach after scheduling | 30 | 8115 | 8708 | 8715 | 8836 |
| Second job (`test`) start, same node, volume still attached | 30 | 7897 | 9073 | 9390 | 10022 |
| Third job (`package`) start, same node, volume still attached | 30 | 4283 | 4895 | 4897 | 4923 |
| Completion lag (container done -> Job deleted) | 90 | 2322 | 2525 | 2539 | 2579 |
| Handoff (container done -> next Job created) | 60 | 2322 | 2536 | 2539 | 2578 |
| Pipeline duration (submit -> response) | 30 | 40823 | 41271 | 41291 | 41297 |
| Overhead (duration - time pods ran) | 30 | 30199 | 30894 | 31367 | 31530 |

- A run that sleeps 9 s takes about 41 s; about 30 s of that is outside the job
  containers.
- The first job's ~11 s is mostly block storage. The executor creates the Job
  right after the PVC, without waiting for it to bind. The pod is unschedulable
  until the PVC is Bound (~1.5 s, `FailedScheduling: unbound immediate
  PersistentVolumeClaims`), then waits ~8.1 s for the DigitalOcean volume to
  attach.
- In E1 every later stage ran on the same node as the stage before, with the
  volume still attached and no attach wait. Scheduling took ~14 ms. Still, the
  second job took 7.9 s p50 from creation to running (up to 10.0 s), and the
  third took 4.3 s (up to 4.9 s). The harness does not see mount or kubelet
  events, so these times are not split further, and the difference between the
  two stages is not explained here.
- Each stage boundary costs ~2.3 s between one container finishing and the next
  Job being created. That covers the executor's status poll, log capture and
  foreground delete.

Summary: [`results/e1/summary.json`](results/e1/summary.json).

## Q2. Throughput (E2)

Closed loop, N workers submitting `linear3` back to back, 5-minute window from
the moment all N workers have sent their first request.

| N | completed in window | completed/min (protocol throughput) | succeeded | failed | succeeded/min | duration p50 / p90 / max (s) | failure causes (all runs of the level) | stage moved to other node |
| ---: | ---: | ---: | ---: | ---: | ---: | --- | --- | ---: |
| 1 | 7 | 1.4 | 7 | 0 | 1.4 | 41.2 / 41.2 / 41.2 | none | 0 of 16 |
| 2 | 20 | 4.0 | 8 | 12 | 1.6 | 40.7 / 42.3 / 42.3 | 6 x 409 AlreadyExists, 6 x 404 NotFound | 0 of 20 |
| 4 | 31 | 6.2 | 26 | 5 | 5.2 | 41.2 / 41.3 / 45.2 | 3 x 409, 3 x 404 | 0 of 58 |
| 8 | 45 | 9.0 | 41 | 4 | 8.2 | 49.3 / 85.6 / 136.5 | 2 x 409, 2 x 404 | 19 of 98 |
| 16 | 50 | 10.0 | 35 | 15 | 7.0 | 73.4 / 176.0 / 383.6 | 8 x 409, 7 x 404 | 29 of 102 |

Durations and node moves are over successful runs. Failure causes come from
the server's ERROR log lines (amendment 1).

Throughput as the protocol defines it (runs completed in the window per
minute) keeps rising through N = 16, but well below linear: 10.0/min at
N = 16, against 22.4 if each worker matched N = 1. Counting only successful
runs, the rate peaks at N = 8 (8.2/min) and falls at N = 16 (7.0/min), because
failures grow. The successful-run rate is the one a user of the system sees.
Three things hold both rates back:

1. **Job-name collisions fail pipelines from N = 2.** The executor names a Job
   `cicd-job-<job>-<System.currentTimeMillis()>`. Two runs that create the same
   stage's Job in the same millisecond get the same name. The second create
   fails with 409, its `finally` block deletes the first run's Job, and the
   first run fails with 404. In every window, each colliding name had both a
   409 and a 404, so each collision failed at least two pipelines. At N = 16
   one name was hit by three runs: two got 409, one got 404. At N = 2 the two
   workers started together and their runs took nearly the same time, so they
   stayed in step: 10 of their 11 submit pairs were within 1.52 s of each
   other, and 12 of 22 runs failed in 6 collisions. The barrier start probably
   makes this more frequent than random arrivals would. That was not measured.
   The name scheme cannot tell two pipelines apart when they advance in step.
2. **Later stages can land on the other node.** The executor sets no node
   affinity, so nothing keeps a run's next stage on the node where its
   ReadWriteOnce volume is attached. Up to N = 4 every stage stayed on its
   node. At N = 8, 19 of 98 stage transitions moved to the other node, and
   job start for those was p50 24.3 s, max 83.5 s, mostly waiting for the
   volume to detach and re-attach (`FailedAttachVolume: ... waiting on
   detach`). At N = 16, 29 moved, with job start p50 52.4 s and p90 300.5 s.
3. **DigitalOcean API rate limiting.** At N = 8 and 16 the CSI driver's calls
   to the DigitalOcean API returned `429 Too many requests` on volume create,
   attach and delete. Each run creates, attaches, detaches and deletes one
   volume. At N = 16, PVC provisioning was p50 3.2 s but p90 33.4 s (max
   65.0 s, against 1.5 s / 2.2 s in E1), and first job start was p90 47.8 s.

Summaries: `results/e2-n{1,2,4,8,16}/summary.json`.

## Q3. Node drain mid-pipeline

### D1: drain the node running the job pod (3 times)

The `drain` pipeline's `hold` job (sleep 120) was steered onto node B. The
server stayed on node A.

| Rep | hold running -> drain start | drain start -> response | result | left 60 s after the response |
| --- | ---: | ---: | --- | --- |
| 1 | 12.5 s | 1.98 s | failed: `hold failed: Command failed with exit code: 1` | nothing (no Job, no workspace PVC, no volume) |
| 2 | 12.3 s | 1.55 s | same | nothing |
| 3 | 11.5 s | 1.91 s | same | nothing |

Drain start is when the harness first sees node B unschedulable. The protocol
asked for the drain 10 s after the pod was running. The driver's 2 s polling
and kubectl startup added 1.5–2.5 s.

- The executor reports a drained job pod within 2 s, and cleans up its Job,
  PVC and volume.
- The message is wrong. The pod was evicted, and its container was later
  killed with exit code 137 after the 30 s grace period. The reply says "exit
  code 1", because `waitForJob` returns only 0 or 1, and the reply carries no
  eviction reason.

### D2: drain the node running the CI/CD server (2 times)

The hold job ran on one node. The other node, which held the server, MongoDB
and the observability pods, was drained. That node was already cordoned for
steering, so drain start here is the first eviction the harness sees on it.

| Rep | first eviction -> request fails | submit -> request fails | first eviction -> new server pod Ready | left 5 min after the drain |
| --- | ---: | ---: | ---: | --- |
| 1 | 0.45 s | 23.4 s | 12.7 s (pulled the 216 MB image on the other node: 11.6 s) | the hold Job (Complete), PVC `workspace-run-4` and its 1 GiB volume |
| 2 | 0.40 s | 23.2 s | 1.45 s (image already on the node) | the hold Job (Complete), PVC `workspace-run-1` and its 1 GiB volume |

- The in-flight request ended with the connection closed
  (`RemoteDisconnected`). Nothing reports the run's outcome afterwards.
- The hold Job ran on to completion on the undrained node. With the server
  gone, nothing deleted the Job, the PVC or the volume. These leftovers stay
  until removed by hand, and the volume keeps costing money.
- "Ready" for the new server pod means the pod's Ready condition. The chart
  defines no readiness probe for the server, so Ready does not prove the server
  was accepting requests.
- **MongoDB lost its state on reschedule.** The chart's MongoDB has no
  persistent volume. After each drain the next `linear3` run got run number 1
  again; before the drains, that pipeline had reached run 216.
  - After D2-1, the run used `workspace-run-1` and succeeded in 42.9 s.
  - After D2-2, it also needed `workspace-run-1`. That PVC was still there from
    the interrupted `doks-drain` run 1, so the run failed in 1.4 s with `Failed
    to create workspace PVC`.
  - The PVC name includes the run number but not the pipeline name, so two
    pipelines with the same run number collide. The MongoDB reset made that
    happen right away.

Summaries: `results/d1-{1,2,3}/summary.json`, `results/d2-{1,2}/summary.json`
and `summary-after.json`. The drain intervals above are computed from each
experiment's `events.jsonl` and `submits.jsonl` (node `unschedulable` and pod
`deleting` transitions against `t_response`). `analyze.py` does not compute
them yet.

## Chart finding during install

`helm install --wait` timed out on DOKS. Prometheus, Loki, Tempo and Grafana
could not write to their root-owned block-storage volumes, because the chart
sets no pod `securityContext`/`fsGroup`. kind's local-path volumes had hidden
this. The run continued with a runtime `kubectl patch` (amendment 2). Crash logs
are in `results/snapshots/install-crash-*.log`.

## Problems found in the parts I wrote, and fixes to make

Each of these is shown by the data above. None was fixed here, because the
protocol measures the shipped code.

1. **Fixed in PR #2.** Job names collided across concurrent runs
   (`currentTimeMillis`), and a failed create deleted a Job the run did not
   own. Jobs now use `generateName`, and only a Job the run created is
   deleted.
2. **Fixed in PR #2.** A run's later stages were not pinned to the node
   holding its ReadWriteOnce volume. Later stages now get a preferred node
   affinity for the previous stage's node.
3. **Fixed in PR #2.** Workspace PVC names included only the run number.
   They now carry the pipeline name, the run number and a server-generated
   suffix.
4. Losing the server leaves Jobs, PVCs and volumes behind. Fix: owner references
   or labels plus a reaper on server start-up, and bounded waits in
   `waitForJob`. Since PR #2 there is one more case: if the API server
   commits a Job create but the response is lost, the executor never learns
   the generated name, so it cannot delete that Job.
5. Failure messages lose the cause (eviction is shown as exit code 1). Fix:
   surface the pod's termination reason.
6. Chart: a configurable pod security context (`fsGroup`) for the
   observability stack, a readiness probe for the server, and a persistent
   volume for MongoDB.

## Deviations from the protocol

All are disclosed above. They are collected here.

- **Install** (amendment 2): the observability Deployments were patched with
  `fsGroup` at runtime, and the rest of `drive.sh install` was run by hand.
- **Throughput:** the table gives the protocol's completed-per-minute figure
  and also a succeeded-per-minute figure. The scaling discussion uses both.
- **D1 timing:** the drain started 11.5–12.5 s after the hold pod was running,
  not 10 s.
- **D2 drain start:** measured from the first eviction on the drained node,
  because that node was already cordoned for steering. "Node A" is the
  server's node at the start of each repetition: node `…3t6iui` in D2-1 and
  node `…3t6iuv` in D2-2, since the server had moved in D2-1.
- **Drain intervals:** computed from the committed events and submits as
  described in Q3, not by `analyze.py`.
- **Driver version:** the measurements ran with `drive.sh` as of `822478b`.
  `779eb53` later changed only how `cmd_clean` passes object names to kubectl
  (for shellcheck). The objects deleted and the flags are the same.

## Known limits of the harness

These did not affect the numbers above, but they matter for reuse.

- `analyze.py` opens a new object incarnation on every `LIST` record. After a
  watch re-list in the middle of a run, a Job could be split in two, and
  intervals would be lost without a warning. No experiment slice here contains
  a re-list, because the watch ran without errors.
- `analyze.py runs` reports `overhead_ms` and completion lag for failed runs,
  where they mean nothing. D1's negative overhead is an example.
- `drive.sh` calls kubectl without `--request-timeout`, so a hung API call is
  not bounded. `cmd_clean` and its PV-gone check treat a kubectl error as
  "nothing left". Under `set -e`, a submit timeout in E1 or E2 exits before
  the end mark and the cleanup. No wait timed out in this run (`drive.log`).
- The drain intervals have no script in the repo.
- From the re-test: `drive.sh install` does not wait for the konnectivity
  agents before `kubectl cp`/`exec`, so on a brand-new DOKS cluster the first
  attempt can fail with "No agent available". It was re-run by hand; see
  `results/retest/observations.md`. Its `kubectl cp`/`exec` calls have no
  timeout. A failed `rollout status` in the jar overlay exits without a log
  line. The logged server image ID reads the first pod listed, which during
  a rollout may be the old one. The image ID itself is unchanged across
  rollouts here. These were left as run, so the committed driver is the one
  that produced the data.

## Re-test after the fixes (2026-12-17)

Amendment 3 (`f87d8ef`) set this run up before it started.
- **Same as the first run:** cluster shape (DOKS `sfo2`, 2 x `c-4`, non-HA)
  and server image (v0.1.5 digest).
- **Server jar:** built from fork `main` at `2842f38` (sha256
  `fecd7377…c9c38e`). It was mounted over the image's `/app/app.jar` on
  both nodes, and the hash was checked in the running server pod
  (`results/retest/observations.md`).
- **Kubernetes:** 1.37.2 again, but a different DigitalOcean patch. The
  first run used `1.37.2-do.1`. A create with `1.37.2-do.2` (offered the day
  before) was rejected as an invalid slug, and `1.37.2-do.3` was the 1.37.2
  version then offered, so the re-test ran `do.3`. Allocatable, the attach
  limit (15) and the CSI driver (v4.22.0) matched the first run
  (`results/retest/env.json`).
- **Timeline:**
  - Created 04:08:22Z.
  - First install attempt stopped because the konnectivity agents were not
    ready yet. It was re-run at 04:14:44Z.
  - E1 04:16–04:38Z, E2 04:38–05:11Z, D2 05:11–05:18Z.
  - Cluster deleted at 05:19Z. At 05:22Z the API showed no node Droplets,
    volumes or load balancers.
  - About $2.46 on the invoice: about $0.27 for the cluster and about $2.19
    for the ~219 short-lived 1 GB persistent volumes the suite created, each
    billed at least $0.01. An earlier estimate of $0.31 counted node hours
    only. Deleted volumes no longer show in the API listings, so only the
    invoice shows this charge.
  - The kubeconfig token was revoked afterwards (HTTP 200, then 401 on use).

### E1: unchanged, as expected

Sequential runs had no collisions or node moves before, so the fixes should
not change them. They did not.

| Interval (ms) | first run p50 / p90 / max | re-test p50 / p90 / max |
| --- | --- | --- |
| Pipeline start | 10970 / 11978 / 12481 | 10646 / 12092 / 12984 |
| PVC provisioning | 1504 / 2176 / 3003 | 1480 / 2452 / 3206 |
| First job start | 10921 / 11923 / 12421 | 10589 / 12042 / 12908 |
| of which volume attach | 8115 / 8708 / 8836 | 8050 / 8508 / 8833 |
| `test` job start | 7897 / 9073 / 10022 | 8122 / 9045 / 9911 |
| `package` job start | 4283 / 4895 / 4923 | 4516 / 4828 / 4843 |
| Handoff | 2322 / 2536 / 2578 | 2337 / 2541 / 2589 |
| Pipeline duration | 40823 / 41271 / 41297 | 40834 / 41259 / 41362 |

All 30 measured runs succeeded in both runs (n = 30 runs, 90 jobs).

### E2: no failures, stages stay on their node

| N | succeeded/min, first run -> re-test | failed in window | stage moved to other node | duration p90 (s) |
| ---: | --- | --- | --- | --- |
| 1 | 1.4 -> 1.4 | 0 -> 0 | 0 of 16 -> 0 of 16 | 41.2 -> 41.2 |
| 2 | 1.6 -> 2.8 | 12 -> 0 | 0 of 20 -> 0 of 32 | 42.3 -> 41.2 |
| 4 | 5.2 -> 5.6 | 5 -> 0 | 0 of 58 -> 0 of 64 | 41.3 -> 42.2 |
| 8 | 8.2 -> 10.6 | 4 -> 0 | 19 of 98 -> 0 of 122 | 85.6 -> 43.8 |
| 16 | 7.0 -> 10.2 | 15 -> 0 | 29 of 102 -> 4 of 134 | 176.0 -> 417.1 |

- **No `409 AlreadyExists` or `404 NotFound` failure at any N.** All 184 runs
  of the five levels succeeded: 8, 16, 32, 61 and 67.
- **Completed runs per minute** (the protocol's throughput) went 1.4, 2.8,
  5.6, 10.6 and 10.2 at N = 1 to 16. They are lower than the first run's at
  N = 2 and 4 (4.0 and 6.2) only because failed runs ended early and were
  counted as completed there.
- **Node pinning.** At N = 8, no stage moved nodes. Duration p90 fell from
  85.6 s to 43.8 s, and max from 136.5 s to 52.3 s. At N = 16, 4 of 134
  transitions still moved. The affinity is preferred, not required. During
  the N = 16 run the scheduler reported nodes at their volume limit in 16
  distinct `exceed max volume count` events (19 in the first run).
- **N = 16 has a worse tail in this run.** Successful runs per minute rose
  from 7.0 to 10.2, and no run failed, but duration p90 went from 176 s to
  417 s (p95 418 s, max 632 s, so a group of slow runs):
  - PVC provisioning p90 went from 33.4 s to 313.7 s, and first job start
    p90 from 47.8 s to 374.2 s.
  - Distinct `ProvisioningFailed` events with DigitalOcean's `429 Too many
    requests` rose from 88 to 163.
  - This is one run per arm, on a different DigitalOcean patch version.
    The first run's p90 covers 51 successful runs (15 failed runs left
    out); the re-test's covers 67.
  - One possible explanation: with no run failing early, all 16 pipelines
    hold a volume at the same time, which would mean more storage API
    calls per minute. That is a hypothesis. This run cannot separate it from
    other API traffic in the account.
  - The slow part is consistent with DigitalOcean's storage API (PVC
    provisioning under 429s), not with the executor's own steps.

### D2: the run after the drain gets its own PVC

| | first run (D2-1 / D2-2) | re-test |
| --- | --- | --- |
| first eviction -> in-flight request fails | 0.45 s / 0.40 s | 0.44 s |
| first eviction -> new server pod Ready | 12.7 s / 1.45 s | 10.7 s |
| left 5 min after the drain | hold Job, its PVC and volume | hold Job, PVC `workspace-doks-drain-1-vjjd9` and its volume |
| next `linear3` run | run 1; D2-2 failed in 1.4 s (`workspace-run-1` already existed) | run 1 again, PVC `workspace-doks-linear3-1-ddkw4`, succeeded in 42.5 s |

MongoDB lost its state again, and the next run got run number 1 while the
interrupted `doks-drain` run 1 still held its PVC. That is the D2-2 situation
that failed before; it now succeeds. As predicted, the cut-off request and the
orphaned Job, PVC and volume are unchanged, because PR #2 does not address
them.

### Predictions against outcomes

Each item amendment 3 stated before the run, and what the run showed:

| Amendment 3 expected | Outcome |
| --- | --- |
| No `409` / `404` failures at any N | Held: 0 failures in 184 runs |
| Few or no stage moves at N = 8 and 16 | Held: 0 of 122 at N = 8, 4 of 134 at N = 16 |
| Successful-run rate equals completed-run rate at N = 2 and 16 | Held: 2.8 = 2.8 and 10.2 = 10.2 per minute |
| E1 within run-to-run variation | Held: every E1 p50 within 0.4 s of the first run |
| `linear3` succeeds after D2 | Held: run 1 succeeded with its own PVC |
| Orphaned Job and PVC after D2 unchanged | Held: both still present 5 min after the drain |
| DigitalOcean 429s unchanged, following volume churn rather than the executor | **Did not hold:** distinct 429 provisioning events rose from 88 to 163, and the N = 16 tail grew |

Summaries: `results/retest/{e1,e2-n1,e2-n2,e2-n4,e2-n8,e2-n16,d2-1}/summary.json`.
Hand readings: `results/retest/observations.md`.

## What these numbers will not support

As in the protocol: no build or test performance (the jobs sleep), no cold
image pulls, no other node sizes, autoscaling, HA control planes or clouds, and
nothing about teammates' parts of the system. The DigitalOcean rate-limit
behaviour is from one account on one day.

## Files

```
results/
  env.json, drive.log
  e1/ e2-n1/ e2-n2/ e2-n4/ e2-n8/ e2-n16/   events.jsonl, submits.jsonl, summary.json
  d1-1/ d1-2/ d1-3/                          events.jsonl, submits.jsonl, summary.json
  d2-1/ d2-2/                                plus submits-after.jsonl, summary-after.json
  server-logs/server-pod-{1,2,3}.log         the server pod before D2-1, between D2-1 and D2-2, after D2-2
  snapshots/                                 jobs/PVCs/PVs/VolumeAttachments after each drain, drain logs, install crash logs,
                                             teardown.txt (teardown, API checks, spend basis)
```

Each experiment's `events.jsonl` is cut from the harness's full watch log
between that experiment's start and end marks. For E1 and E2 at N = 16, the
summary from the slice equals the summary from the full log.
