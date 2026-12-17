# Re-test observations (hand readings, in order; times UTC)

- 2026-12-17 04:07Z  DigitalOcean API: droplet-list showed only two unrelated Droplets (a demo and
  another benchmark's c-4); DOKS cluster list empty.
- 04:08Z  doks-create-cluster with version 1.37.2-do.2 returned 422 "invalid version slug";
  doks-list-options then offered 1.37.2-do.3 (Kubernetes 1.37.2), 1.36.6-do.3, 1.35.10-do.3.
- 04:08:22Z  cluster pipeci-doks-retest created: id 4f32efdb-ab7e-47f2-9196-52847e2ce0b0,
  sfo2, 1.37.2-do.3, non-HA, node pool ec015c4e-49e3-4273-b2fc-69862556940b with 2 x c-4.
- 04:13:50Z  kubectl get nodes: pipeci-pool-3tdw6x Ready (age 31 s), pipeci-pool-3tdw6y Ready (age 44 s), v1.37.2.
- 04:14:18Z  first `drive.sh install` stopped at the jar copy: "Error from server: error dialing
  backend: No agent available" (kubectl exec/cp go through konnectivity, whose agents were not up
  yet on the new cluster). The helm release, fsGroup patch and jar-loader DaemonSet were already
  applied; every install step is idempotent, so install was re-run after the agents were ready.
- 04:16:15Z  `kubectl exec deploy/pipeci-cicd-server -- sha256sum /app/app.jar` (server pod on pipeci-pool-3tdw6x): fecd73774faaf5ca3b32ef4adb220b6aaeda68df542806de74879b70c2c9c38e  /app/app.jar
- 05:19:04Z  after `helm uninstall pipeci --wait`, deleting the bench DaemonSets, harness pod and ConfigMap, and `kubectl delete pvc --all`: `kubectl get pv,pvc,volumeattachments` -> No resources found 
- 05:19:16Z  DigitalOcean API volume-list: empty. doks-delete-cluster 4f32efdb: "deleted successfully".
- 05:22Z  DigitalOcean API: droplet-list shows neither node Droplet (only the two unrelated
  Droplets from before); DOKS cluster list, load balancer list and volume-list all empty.
- 05:22:25Z  kubeconfig token (issued by doks-get-credentials, 7-day expiry) revoked on the user's yes:
  POST /v1/oauth/revoke -> HTTP 200; an account read with it afterwards -> HTTP 401.
