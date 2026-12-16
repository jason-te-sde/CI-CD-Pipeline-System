#!/usr/bin/env bash
# Drives the experiments in PROTOCOL.md against the cluster in $KUBECONFIG.
#
#   drive.sh install          cordon node B, install the chart, pre-pull, start the harness on A;
#                             with SERVER_JAR=<server-all.jar>, run that jar in the server image
#   drive.sh env              record nodes, versions and storage into results/env.json
#   drive.sh e1               start latency: 2 warm-up + 30 sequential linear3 runs
#   drive.sh e2 [N...]        throughput: closed loop, 5 min window per N (default 1 2 4 8 16)
#   drive.sh d1 <i>           drain the node under a running job pod
#   drive.sh d2 <i>           drain the node under the CI/CD server
#   drive.sh collect <label>  copy the harness's /data to results/raw/<label>
#   drive.sh clean <label>    record and delete leftover workspace PVCs and cicd Jobs
#
# Every wait is bounded; a wait that hits its ceiling is logged as TIMEOUT.
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
OUT=${OUT:-$HERE/results}
SERVER_IMAGE=jasonte/cs7580fteam@sha256:541774e776c6e82f2d086feaf56d4db08b38a4f09d4ab568aaa79d78d3c7d942
URL=http://pipeci-cicd-server-service:8080/api/pipelines/run
SERVER_SELECTOR=app=pipeci-cicd-server
E1_RUNS=${E1_RUNS:-32}
SERVER_JAR=${SERVER_JAR:-}
# Data-directory owners of the observability images; the chart sets no fsGroup (amendment 2).
OBS_FSGROUPS="prometheus:65534 loki:10001 tempo:10001 grafana:472"
E2_WINDOW=${E2_WINDOW:-300}

mkdir -p "$OUT/snapshots" "$OUT/raw"

log() { printf '%s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$*" | tee -a "$OUT/drive.log" >&2; }

# wait_for <seconds> <description> <command...>: poll every 2 s until the command succeeds.
wait_for() {
  local limit=$1 what=$2
  shift 2
  local end=$((SECONDS + limit))
  until "$@" >/dev/null 2>&1; do
    if ((SECONDS >= end)); then
      log "TIMEOUT after ${limit}s: $what"
      return 1
    fi
    sleep 2
  done
}

h() { kubectl exec pipeci-bench -- "$@"; }
mark() { h python /bench/pipeci_bench.py mark --out /data/events.jsonl --name "$1"; }

workers() {
  kubectl get nodes -l '!node-role.kubernetes.io/control-plane' \
    -o jsonpath='{range .items[*]}{.metadata.name}{"\n"}{end}' | sort
}

server_node() {
  kubectl get pods -l "$SERVER_SELECTOR" -o json | jq -r '
    [.items[] | select(.metadata.deletionTimestamp == null and .status.phase == "Running")][0].spec.nodeName // empty'
}

other_node() { workers | grep -vx "$1" | head -1; }

harness_node() { kubectl get pod pipeci-bench -o jsonpath='{.spec.nodeName}'; }

deploy_harness() {
  local node=$1
  kubectl create configmap pipeci-bench-code \
    --from-file="$HERE/harness/pipeci_bench.py" \
    --from-file="$HERE/pipelines/linear3.yaml" \
    --from-file="$HERE/pipelines/drain.yaml" \
    --dry-run=client -o yaml | kubectl apply -f - >/dev/null
  sed "s/NODE_NAME/$node/" "$HERE/k8s/harness.yaml" | kubectl apply -f - >/dev/null
  kubectl wait --for=condition=Ready pod/pipeci-bench --timeout=300s >/dev/null
  log "harness ready on $node"
}

move_harness() {
  local node=$1
  [[ "$(harness_node)" == "$node" ]] && return 0
  cmd_collect "before-move-to-$node-$(date -u +%H%M%S)"
  kubectl delete pod pipeci-bench --wait=true --timeout=60s >/dev/null
  deploy_harness "$node"
}

# submit <tag> <pipeline file> <harness submit args...>: start detached in the harness; see wait_submit.
submit() {
  local tag=$1 pipeline=$2
  shift 2
  h sh -c "nohup python -u /bench/pipeci_bench.py submit --url $URL --pipeline /bench/$pipeline \
    --out /data/submits-$tag.jsonl --tag $tag $* > /data/submit-$tag.log 2>&1 &"
  log "submit $tag started ($pipeline $*)"
}

submit_done() { h grep -q '"type":"submit-end"' "/data/submits-$1.jsonl"; }

wait_submit() {
  local tag=$1 limit=$2
  wait_for "$limit" "submit $tag" submit_done "$tag" || return 1
  log "submit $tag finished: $(h sh -c "grep -c '\"kind\":\"submit\"' /data/submits-$tag.jsonl") requests"
}

hold_pod_running() {
  [[ -n "$(hold_pod_node)" ]]
}

# The executor labels the Job, not its pod template, so pods are found by the
# controller's job-name label.
hold_pod_node() {
  kubectl get pods --field-selector=status.phase=Running -o json | jq -r '
    [.items[] | select((.metadata.labels["job-name"] // "") | startswith("cicd-job-hold-"))][0].spec.nodeName // empty'
}

server_ready_off() {
  local avoid=$1
  kubectl get pods -l "$SERVER_SELECTOR" -o json | jq -e --arg avoid "$avoid" '
    [.items[] | select(.metadata.deletionTimestamp == null)
              | select(.spec.nodeName != $avoid)
              | select(any(.status.conditions[]?; .type == "Ready" and .status == "True"))]
    | length > 0' >/dev/null
}

snapshot() {
  local name=$1
  kubectl get jobs,pvc,pv,volumeattachments -o json >"$OUT/snapshots/$name.json"
  {
    echo "# $name $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    kubectl get jobs,pvc,pv,volumeattachments -o wide 2>&1
  } >"$OUT/snapshots/$name.txt"
  log "snapshot $name: $(jq '[.items[] | select(.kind=="Job" and (.metadata.name|startswith("cicd-job-")))] | length' "$OUT/snapshots/$name.json") cicd Jobs, $(jq '[.items[] | select(.kind=="PersistentVolumeClaim" and (.metadata.name|startswith("workspace-")))] | length' "$OUT/snapshots/$name.json") workspace PVCs"
}

cmd_clean() {
  local label=$1
  local pvcs jobs
  jobs=$(kubectl get jobs -o name | grep '/cicd-job-' || true)
  pvcs=$(kubectl get pvc -o name | grep '/workspace-' || true)
  if [[ -z "$jobs$pvcs" ]]; then
    log "clean $label: nothing left over"
    return 0
  fi
  log "clean $label: leftover $(echo "$jobs $pvcs" | xargs)"
  # One object name per line; xargs passes each as its own argument.
  [[ -n "$jobs" ]] && printf '%s\n' "$jobs" | xargs kubectl delete --cascade=foreground --timeout=120s >/dev/null
  [[ -n "$pvcs" ]] && printf '%s\n' "$pvcs" | xargs kubectl delete --timeout=120s >/dev/null
  wait_for 300 "workspace PVs gone after clean $label" \
    sh -c "! kubectl get pv -o jsonpath='{range .items[*]}{.spec.claimRef.name}{\"\\n\"}{end}' | grep -q '^workspace-'"
  log "clean $label: done"
}

patch_fsgroups() {
  local pair d g
  for pair in $OBS_FSGROUPS; do
    d=${pair%%:*}
    g=${pair##*:}
    kubectl patch deployment "pipeci-$d" --type merge \
      -p "{\"spec\":{\"template\":{\"spec\":{\"securityContext\":{\"fsGroup\":$g}}}}}" >/dev/null
  done
  log "install: fsGroup set on the observability Deployments ($OBS_FSGROUPS)"
}

# load_server_jar <jar>: copy the jar to /var/tmp/pipeci-server on every node, check it, and
# mount it over /app/app.jar in the server pod. The image (JRE, OS, git) stays the released one.
load_server_jar() {
  local jar=$1 sum pod node remote
  sum=$(shasum -a 256 "$jar" | cut -d' ' -f1)
  kubectl apply -f "$HERE/k8s/jar-loader.yaml" >/dev/null
  kubectl rollout status ds/pipeci-bench-jar-loader --timeout=300s >/dev/null
  for pod in $(kubectl get pods -l app=pipeci-bench-jar-loader -o jsonpath='{.items[*].metadata.name}'); do
    node=$(kubectl get pod "$pod" -o jsonpath='{.spec.nodeName}')
    kubectl cp "$jar" "$pod:/target/server-all.jar" >/dev/null
    remote=$(kubectl exec "$pod" -- sha256sum /target/server-all.jar | cut -d' ' -f1)
    if [[ "$remote" != "$sum" ]]; then
      log "install: server jar on $node has sha256 $remote, expected $sum"
      return 1
    fi
    log "install: server jar on $node, sha256 $sum"
  done
  kubectl patch deployment pipeci-cicd-server --type strategic -p '{"spec":{"template":{"spec":{
    "volumes":[{"name":"server-jar","hostPath":{"path":"/var/tmp/pipeci-server/server-all.jar","type":"File"}}],
    "containers":[{"name":"cicd-server","volumeMounts":[{"name":"server-jar","mountPath":"/app/app.jar","readOnly":true}]}]}}}}' >/dev/null
  kubectl rollout status deploy/pipeci-cicd-server --timeout=300s >/dev/null
  log "install: server pod runs $(basename "$jar") with sha256 $sum"
}

cmd_install() {
  local a b d
  read -r a b <<<"$(workers | xargs)"
  [[ -n "$a" && -n "$b" ]] || { log "need two worker nodes, got: $(workers | xargs)"; exit 1; }
  log "install: chart pods go to $a, $b cordoned during install"
  kubectl cordon "$b" >/dev/null
  helm upgrade --install pipeci "$REPO/helm/cicd-chart" --set "server.image=$SERVER_IMAGE"
  patch_fsgroups
  [[ -z "$SERVER_JAR" ]] || load_server_jar "$SERVER_JAR"
  for d in $(kubectl get deployments -o name); do
    kubectl rollout status "$d" --timeout=600s >/dev/null || { log "install: TIMEOUT waiting for $d"; exit 1; }
  done
  log "install: server image ID $(kubectl get pods -l "$SERVER_SELECTOR" -o jsonpath='{.items[0].status.containerStatuses[0].imageID}')"
  kubectl apply -f "$HERE/k8s/prepull.yaml" >/dev/null
  kubectl rollout status ds/pipeci-bench-prepull --timeout=300s
  deploy_harness "$a"
  kubectl uncordon "$b" >/dev/null
  kubectl get pods -o wide | tee -a "$OUT/drive.log"
}

cmd_env() {
  local tmp
  tmp=$(mktemp -d)
  kubectl get nodes -o json >"$tmp/nodes.json"
  kubectl get storageclass -o json >"$tmp/sc.json"
  kubectl get csinode -o json >"$tmp/csinode.json"
  kubectl get csidriver -o json >"$tmp/csidriver.json" 2>/dev/null || echo '{"items":[]}' >"$tmp/csidriver.json"
  kubectl version -o json >"$tmp/version.json"
  kubectl get pods -A -o json >"$tmp/pods.json"
  python3 - "$tmp" "$OUT/env.json" "$SERVER_IMAGE" <<'PY'
import json, sys, os
d, out, image = sys.argv[1], sys.argv[2], sys.argv[3]
load = lambda n: json.load(open(os.path.join(d, n)))
nodes = load("nodes.json")["items"]
csinodes = {c["metadata"]["name"]: c for c in load("csinode.json")["items"]}
def attach_limits(name):
    drivers = (csinodes.get(name, {}).get("spec") or {}).get("drivers") or []
    return {dr["name"]: (dr.get("allocatable") or {}).get("count") for dr in drivers}
env = {
    "server_image": image,
    "kubernetes": load("version.json").get("serverVersion", {}).get("gitVersion"),
    "nodes": [{
        "name": n["metadata"]["name"],
        "instance_type": n["metadata"].get("labels", {}).get("node.kubernetes.io/instance-type"),
        "region": n["metadata"].get("labels", {}).get("topology.kubernetes.io/region"),
        "capacity": {k: n["status"]["capacity"].get(k) for k in ("cpu", "memory", "pods")},
        "allocatable": {k: n["status"]["allocatable"].get(k) for k in ("cpu", "memory", "pods")},
        "kubelet": n["status"]["nodeInfo"]["kubeletVersion"],
        "runtime": n["status"]["nodeInfo"]["containerRuntimeVersion"],
        "kernel": n["status"]["nodeInfo"]["kernelVersion"],
        "os": n["status"]["nodeInfo"]["osImage"],
        "csi_attach_limits": attach_limits(n["metadata"]["name"]),
    } for n in nodes],
    "storage_classes": [{
        "name": s["metadata"]["name"],
        "default": s["metadata"].get("annotations", {}).get("storageclass.kubernetes.io/is-default-class"),
        "provisioner": s["provisioner"],
        "binding_mode": s.get("volumeBindingMode"),
        "reclaim": s.get("reclaimPolicy"),
        "parameters": s.get("parameters", {}),
    } for s in load("sc.json")["items"]],
    "csi_drivers": [c["metadata"]["name"] for c in load("csidriver.json")["items"]],
    "csi_images": sorted({c["image"] for p in load("pods.json")["items"]
                          if p["metadata"]["namespace"] == "kube-system"
                          for c in p["spec"]["containers"] if "csi" in c["image"]}),
    "pod_requests_by_node": {},
}
for p in load("pods.json")["items"]:
    node = p["spec"].get("nodeName")
    if not node or p["status"].get("phase") not in ("Running", "Pending"):
        continue
    agg = env["pod_requests_by_node"].setdefault(node, {"pods": 0, "cpu_m": 0, "memory_mi": 0})
    agg["pods"] += 1
    for c in p["spec"]["containers"]:
        req = (c.get("resources") or {}).get("requests") or {}
        cpu = req.get("cpu", "0")
        agg["cpu_m"] += int(cpu[:-1]) if cpu.endswith("m") else int(float(cpu) * 1000)
        mem = req.get("memory", "0")
        units = {"Ki": 1 / 1024, "Mi": 1, "Gi": 1024, "K": 1 / 1000, "M": 1, "G": 1000}
        for u, f in units.items():
            if mem.endswith(u):
                agg["memory_mi"] += int(float(mem[: -len(u)]) * f)
                break
        else:
            agg["memory_mi"] += int(int(mem) / 1048576)
json.dump(env, open(out, "w"), indent=2)
print(json.dumps(env, indent=2))
PY
  rm -rf "$tmp"
}

cmd_collect() {
  local label=$1 dest="$OUT/raw/$1"
  mkdir -p "$dest"
  kubectl cp "pipeci-bench:/data" "$dest" >/dev/null
  kubectl logs "deploy/pipeci-cicd-server" --tail=-1 >"$dest/server.log" 2>/dev/null || true
  log "collected harness data into raw/$label"
}

cmd_e1() {
  cmd_clean e1-before
  mark e1-start
  submit e1 linear3.yaml --workers 1 --count "$E1_RUNS" --timeout 900 --drain-timeout 2700
  wait_submit e1 2760
  mark e1-end
  cmd_clean e1-after
}

cmd_e2() {
  local levels=("$@")
  ((${#levels[@]})) || levels=(1 2 4 8 16)
  local n
  for n in "${levels[@]}"; do
    cmd_clean "e2-n$n-before"
    mark "e2-n$n-start"
    submit "e2-n$n" linear3.yaml --workers "$n" --duration "$E2_WINDOW" --timeout 900 --drain-timeout 600
    wait_submit "e2-n$n" $((E2_WINDOW + 660))
    mark "e2-n$n-end"
    cmd_clean "e2-n$n-after"
  done
}

cmd_d1() {
  local i=$1 a b node
  a=$(server_node)
  b=$(other_node "$a")
  [[ "$(harness_node)" != "$b" ]] || move_harness "$a"
  log "d1-$i: server on $a, drain target $b"
  cmd_clean "d1-$i-before"
  mark "d1-$i-start"
  kubectl cordon "$a" >/dev/null
  submit "d1-$i" drain.yaml --workers 1 --count 1 --timeout 900 --drain-timeout 900
  if ! wait_for 300 "d1-$i hold pod running" hold_pod_running; then
    kubectl uncordon "$a" >/dev/null
    return 1
  fi
  node=$(hold_pod_node)
  kubectl uncordon "$a" >/dev/null
  if [[ "$node" != "$b" ]]; then
    log "d1-$i: hold pod on $node, expected $b; repetition void"
    wait_submit "d1-$i" 960 || true
    cmd_clean "d1-$i-void"
    return 1
  fi
  sleep 10 # protocol: drain 10 s after the job pod is running
  log "d1-$i: draining $b"
  kubectl drain "$b" --ignore-daemonsets --delete-emptydir-data --timeout=180s \
    >"$OUT/snapshots/d1-$i-drain.log" 2>&1 || log "d1-$i: drain exited non-zero (see snapshots/d1-$i-drain.log)"
  log "d1-$i: drain returned"
  wait_submit "d1-$i" 960 || true
  sleep 60 # protocol: leftovers are checked 60 s after the response
  snapshot "d1-$i-after60s"
  kubectl uncordon "$b" >/dev/null
  mark "d1-$i-end"
  cmd_clean "d1-$i-after"
}

cmd_d2() {
  local i=$1 a b node drain_start left
  a=$(server_node)
  b=$(other_node "$a")
  move_harness "$b"
  log "d2-$i: server on $a, drain target $a, job pod and harness on $b"
  cmd_collect "before-d2-$i"
  cmd_clean "d2-$i-before"
  mark "d2-$i-start"
  kubectl cordon "$a" >/dev/null
  submit "d2-$i" drain.yaml --workers 1 --count 1 --timeout 900 --drain-timeout 900
  wait_for 300 "d2-$i hold pod running" hold_pod_running || { kubectl uncordon "$a" >/dev/null; return 1; }
  node=$(hold_pod_node)
  log "d2-$i: hold pod on $node"
  sleep 10 # protocol: drain 10 s after the job pod is running
  drain_start=$SECONDS
  log "d2-$i: draining $a"
  kubectl drain "$a" --ignore-daemonsets --delete-emptydir-data --timeout=180s \
    >"$OUT/snapshots/d2-$i-drain.log" 2>&1 || log "d2-$i: drain exited non-zero (see snapshots/d2-$i-drain.log)"
  log "d2-$i: drain returned"
  wait_for 300 "d2-$i new server pod ready" server_ready_off "$a" && log "d2-$i: new server pod ready"
  wait_submit "d2-$i" 960 || true
  left=$((300 - (SECONDS - drain_start)))
  ((left > 0)) && sleep "$left" # protocol: leftovers are checked 5 min after the drain started
  snapshot "d2-$i-after5m"
  submit "d2-$i-after" linear3.yaml --workers 1 --count 1 --timeout 900 --drain-timeout 900
  wait_submit "d2-$i-after" 960 || true
  kubectl uncordon "$a" >/dev/null
  mark "d2-$i-end"
  cmd_clean "d2-$i-after"
}

main() {
  local cmd=${1:-}
  shift || true
  case "$cmd" in
    install) cmd_install ;;
    env) cmd_env ;;
    e1) cmd_e1 ;;
    e2) cmd_e2 "$@" ;;
    d1) cmd_d1 "$1" ;;
    d2) cmd_d2 "$1" ;;
    collect) cmd_collect "$1" ;;
    clean) cmd_clean "$1" ;;
    *) sed -n '2,13p' "$0"; exit 2 ;;
  esac
}

main "$@"
