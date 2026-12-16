package fteam.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.Configuration;
import io.kubernetes.client.openapi.apis.BatchV1Api;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1Affinity;
import io.kubernetes.client.openapi.models.V1Container;
import io.kubernetes.client.openapi.models.V1Job;
import io.kubernetes.client.openapi.models.V1JobSpec;
import io.kubernetes.client.openapi.models.V1JobStatus;
import io.kubernetes.client.openapi.models.V1NodeAffinity;
import io.kubernetes.client.openapi.models.V1NodeSelectorRequirement;
import io.kubernetes.client.openapi.models.V1NodeSelectorTerm;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaim;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaimSpec;
import io.kubernetes.client.openapi.models.V1PersistentVolumeClaimVolumeSource;
import io.kubernetes.client.openapi.models.V1PodSpec;
import io.kubernetes.client.openapi.models.V1PodTemplateSpec;
import io.kubernetes.client.openapi.models.V1PreferredSchedulingTerm;
import io.kubernetes.client.openapi.models.V1Volume;
import io.kubernetes.client.openapi.models.V1VolumeMount;
import io.kubernetes.client.openapi.models.V1VolumeResourceRequirements;
import io.kubernetes.client.util.Config;
import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Runs pipeline jobs as Kubernetes Jobs when the server is executing inside a cluster. */
public class KubernetesJobExecutor {

  private static final Logger logger = LoggerFactory.getLogger(KubernetesJobExecutor.class);
  private static final String NAMESPACE = "default";
  // Object names used here must fit a 63-character DNS label; generateName adds 5 characters.
  private static final int MAX_GENERATE_PREFIX = 58;
  private static final String JOB_PREFIX = "cicd-job-";
  private static final String WORKSPACE_PREFIX = "workspace-";
  // Node that last ran a job on each workspace PVC. Shared by all executors in this server
  // process, because each pipeline job creates its own executor; not shared across replicas.
  private static final Map<String, String> WORKSPACE_NODES = new ConcurrentHashMap<>();
  private final BatchV1Api batchApi;
  private final CoreV1Api coreApi;

  /**
   * Creates Kubernetes API clients using the current cluster or local kubeconfig context.
   *
   * @throws Exception when the Kubernetes client cannot be initialized
   */
  public KubernetesJobExecutor() throws Exception {
    this(Config.defaultClient());
    Configuration.setDefaultApiClient(coreApi.getApiClient());
  }

  /**
   * Creates an executor that talks to the API server behind the given client.
   *
   * @param client Kubernetes API client
   */
  KubernetesJobExecutor(ApiClient client) {
    this.batchApi = new BatchV1Api(client);
    this.coreApi = new CoreV1Api(client);
  }

  /**
   * Check if running inside a k8s cluster.
   *
   * @return {@code true} when an in-cluster service account token is available
   */
  public static boolean isInCluster() {
    return new File("/var/run/secrets/kubernetes.io/serviceaccount/token").exists();
  }

  /**
   * Run a pipeline job as a k8s Job.
   *
   * @param image container image (e.g., alpine:3.21)
   * @param scripts shell commands to execute
   * @param pvcName PVC name for workspace mount
   * @param jobLabel unique label for this job (e.g., "compile")
   * @return exit code (0 = success)
   * @throws Exception when the job cannot be created, monitored, or cleaned up
   */
  public int runJob(String image, List<String> scripts, String pvcName, String jobLabel)
      throws Exception {
    if (image == null || image.isBlank()) {
      throw new IllegalArgumentException("Job image is required");
    }
    if (scripts == null || scripts.isEmpty()) {
      return 0;
    }

    String joined = String.join(" && ", scripts);
    String label = dnsLabelPart(jobLabel, MAX_GENERATE_PREFIX - JOB_PREFIX.length() - 1);

    V1Job job =
        new V1Job()
            .apiVersion("batch/v1")
            .kind("Job")
            .metadata(
                new V1ObjectMeta()
                    // The API server appends a random suffix, so two runs that start the same
                    // stage at the same moment get different names.
                    .generateName(JOB_PREFIX + label + "-")
                    .namespace(NAMESPACE)
                    .labels(Map.of("cicd-job", label)))
            .spec(
                new V1JobSpec()
                    .backoffLimit(0)
                    .template(
                        new V1PodTemplateSpec()
                            .spec(
                                new V1PodSpec()
                                    .restartPolicy("Never")
                                    .containers(
                                        List.of(
                                            new V1Container()
                                                .name("job")
                                                .image(image)
                                                .command(List.of("sh", "-c", joined))
                                                .workingDir("/workspace")
                                                .volumeMounts(
                                                    List.of(
                                                        new V1VolumeMount()
                                                            .name("workspace")
                                                            .mountPath("/workspace")))))
                                    .volumes(
                                        List.of(
                                            new V1Volume()
                                                .name("workspace")
                                                .persistentVolumeClaim(
                                                    new V1PersistentVolumeClaimVolumeSource()
                                                        .claimName(pvcName)))))));

    String previousNode = WORKSPACE_NODES.get(pvcName);
    if (previousNode != null) {
      // The workspace volume is ReadWriteOnce and is probably still attached to the node that ran
      // the previous stage. Landing elsewhere means waiting for a detach and a new attach.
      job.getSpec().getTemplate().getSpec().affinity(preferNode(previousNode));
    }

    // Created outside the try block: if the create fails there is no Job of ours to delete.
    V1Job created = batchApi.createNamespacedJob(NAMESPACE, job).execute();
    String jobName = created.getMetadata().getName();
    logger.info("Created k8s job: {}", jobName);
    try {
      int exitCode = waitForJob(jobName);
      logger.info("K8s job {} finished with exit code: {}", jobName, exitCode);

      captureJobPods(jobName, pvcName);

      return exitCode;

    } finally {
      try {
        batchApi.deleteNamespacedJob(jobName, NAMESPACE).propagationPolicy("Foreground").execute();
        logger.info("Deleted k8s job: {}", jobName);
      } catch (ApiException ignore) {
        logger.debug("Failed to delete k8s job {}", jobName, ignore);
      }
    }
  }

  /**
   * Create a PVC for workspace sharing between pipeline jobs.
   *
   * @param pipeline pipeline name
   * @param runNo run number of the pipeline
   * @return created PVC name
   * @throws Exception when PVC creation fails
   */
  public String createWorkspacePvc(String pipeline, int runNo) throws Exception {
    // Run numbers are per pipeline and restart when the database is reset, so the name also
    // carries the pipeline and a suffix chosen by the API server.
    String tail = "-" + runNo + "-";
    int room = MAX_GENERATE_PREFIX - WORKSPACE_PREFIX.length() - tail.length();
    String prefix = WORKSPACE_PREFIX + dnsLabelPart(pipeline, room) + tail;

    V1PersistentVolumeClaim pvc =
        new V1PersistentVolumeClaim()
            .apiVersion("v1")
            .kind("PersistentVolumeClaim")
            .metadata(new V1ObjectMeta().generateName(prefix).namespace(NAMESPACE))
            .spec(
                new V1PersistentVolumeClaimSpec()
                    .accessModes(List.of("ReadWriteOnce"))
                    .resources(
                        new V1VolumeResourceRequirements()
                            .requests(
                                Map.of(
                                    "storage",
                                    new io.kubernetes.client.custom.Quantity("100Mi")))));

    return coreApi
        .createNamespacedPersistentVolumeClaim(NAMESPACE, pvc)
        .execute()
        .getMetadata()
        .getName();
  }

  /**
   * Turns free text into a lowercase DNS-label fragment of at most {@code maxLength} characters.
   */
  static String dnsLabelPart(String text, int maxLength) {
    String part = text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    if (part.length() > maxLength) {
      part = part.substring(0, maxLength);
    }
    part = part.replaceAll("^-+|-+$", "");
    return part.isEmpty() ? "pipeline" : part;
  }

  /**
   * Delete workspace PVC after pipeline run finishes.
   *
   * @param pvcName PVC name to delete
   */
  public void deleteWorkspacePvc(String pvcName) {
    WORKSPACE_NODES.remove(pvcName);
    try {
      coreApi.deleteNamespacedPersistentVolumeClaim(pvcName, NAMESPACE).execute();
    } catch (ApiException ignore) {
      logger.debug("Failed to delete PVC {}", pvcName, ignore);
    }
  }

  /** A pod of a Job: its name and the node it was scheduled to, if any. */
  private record PodRef(String name, String node) {}

  /** Preferred (not required) affinity, so the pod can still run if that node is gone. */
  private static V1Affinity preferNode(String node) {
    return new V1Affinity()
        .nodeAffinity(
            new V1NodeAffinity()
                .preferredDuringSchedulingIgnoredDuringExecution(
                    List.of(
                        new V1PreferredSchedulingTerm()
                            .weight(100)
                            .preference(
                                new V1NodeSelectorTerm()
                                    .matchFields(
                                        List.of(
                                            new V1NodeSelectorRequirement()
                                                .key("metadata.name")
                                                .operator("In")
                                                .values(List.of(node))))))));
  }

  /**
   * Records the node a completed Job ran on and captures its pod logs before deletion.
   */
  private void captureJobPods(String jobName, String pvcName) {
    logger.info("Capturing container logs for k8s job: {}", jobName);
    try {
      List<PodRef> pods = listPodsRaw(jobName);
      logger.info("Found {} pod(s) for job {}", pods.size(), jobName);
      for (PodRef pod : pods) {
        if (pod.node() != null) {
          WORKSPACE_NODES.put(pvcName, pod.node());
        }
      }
      MDC.put("source", "container");
      for (PodRef pod : pods) {
        String podName = pod.name();
        try {
          String logs = coreApi.readNamespacedPodLog(podName, NAMESPACE).execute();
          if (logs != null && !logs.isBlank()) {
            for (String line : logs.split("\n")) {
              logger.info("{}", line);
            }
          }
        } catch (Exception e) {
          logger.warn("Failed to read logs from pod {}: {}", podName, e.getMessage());
        }
      }
      MDC.put("source", "system");
    } catch (Exception e) {
      logger.warn(
          "Failed to capture pod logs for job {}: {} - {}",
          jobName,
          e.getClass().getSimpleName(),
          e.getMessage());
    }
  }

  /**
   * List a Job's pods using raw HTTP to avoid model deserialization issues with newer K8s API
   * versions.
   */
  private List<PodRef> listPodsRaw(String jobName) throws Exception {
    io.kubernetes.client.openapi.ApiClient client = coreApi.getApiClient();
    String selector = URLEncoder.encode("job-name=" + jobName, StandardCharsets.UTF_8);
    String url =
        client.getBasePath()
            + "/api/v1/namespaces/"
            + NAMESPACE
            + "/pods?labelSelector="
            + selector;
    okhttp3.Request request = new okhttp3.Request.Builder().url(url).get().build();
    try (okhttp3.Response response = client.getHttpClient().newCall(request).execute()) {
      String body = response.body().string();
      JsonObject json = JsonParser.parseString(body).getAsJsonObject();
      JsonArray items = json.getAsJsonArray("items");
      List<PodRef> pods = new ArrayList<>();
      for (JsonElement item : items) {
        JsonObject pod = item.getAsJsonObject();
        String name = pod.getAsJsonObject("metadata").get("name").getAsString();
        JsonObject spec = pod.getAsJsonObject("spec");
        JsonElement node = spec == null ? null : spec.get("nodeName");
        pods.add(new PodRef(name, node == null || node.isJsonNull() ? null : node.getAsString()));
      }
      return pods;
    }
  }

  /** Poll k8s Job until it completes. Return exit code. */
  private int waitForJob(String jobName) throws Exception {
    while (true) {
      V1Job job = batchApi.readNamespacedJob(jobName, NAMESPACE).execute();
      V1JobStatus status = job.getStatus();

      if (status != null) {
        if (status.getSucceeded() != null && status.getSucceeded() > 0) {
          return 0;
        }
        if (status.getFailed() != null && status.getFailed() > 0) {
          return 1;
        }
      }

      Thread.sleep(500);
    }
  }
}
