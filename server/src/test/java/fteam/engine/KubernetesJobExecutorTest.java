package fteam.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import fteam.testutil.FakeKubernetesApi;
import io.kubernetes.client.openapi.ApiException;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests the Kubernetes executor against a fake API server. */
class KubernetesJobExecutorTest {

  private static final String IMAGE = "alpine:3.21";
  private static final List<String> SCRIPT = List.of("true");
  private static final String BUILD = "build";
  private static final String AFFINITY = "affinity";

  private FakeKubernetesApi api;

  @BeforeEach
  void startApi() throws IOException {
    api = FakeKubernetesApi.start();
  }

  @AfterEach
  void stopApi() {
    api.close();
  }

  private KubernetesJobExecutor executor() {
    return new KubernetesJobExecutor(api.client());
  }

  private static JsonObject podSpec(FakeKubernetesApi.Request create) {
    return create
        .json()
        .getAsJsonObject("spec")
        .getAsJsonObject("template")
        .getAsJsonObject("spec");
  }

  @Test
  void jobCreateLeavesTheNameToTheApiServer() throws Exception {
    executor().runJob(IMAGE, SCRIPT, "ws-names", BUILD);
    executor().runJob(IMAGE, SCRIPT, "ws-names", BUILD);

    List<FakeKubernetesApi.Request> creates = api.jobCreates();
    assertEquals(2, creates.size());
    for (FakeKubernetesApi.Request create : creates) {
      JsonObject meta = create.json().getAsJsonObject("metadata");
      assertFalse(meta.has("name"), "a fixed name lets two runs collide");
      assertEquals("cicd-job-" + BUILD + "-", meta.get("generateName").getAsString());
    }
    List<FakeKubernetesApi.Request> deletes = api.jobDeletes();
    assertEquals(2, deletes.size());
    assertNotEquals(deletes.get(0).path(), deletes.get(1).path());
  }

  @Test
  void failedJobCreateDeletesNoJob() {
    api.failJobCreates(409);

    assertThrows(
        ApiException.class, () -> executor().runJob(IMAGE, SCRIPT, "ws-conflict", "build"));

    assertTrue(api.jobDeletes().isEmpty(), "a failed create must not delete another run's Job");
  }

  @Test
  void workspacePvcsOfDifferentPipelinesWithTheSameRunNumberDoNotCollide() throws Exception {
    String drain = executor().createWorkspacePvc("doks-drain", 1);
    String linear = executor().createWorkspacePvc("doks-linear3", 1);

    assertNotEquals(drain, linear);
    assertTrue(api.pvcExists(drain));
    assertTrue(api.pvcExists(linear));
  }

  @Test
  void workspacePvcIsCreatedWhenRunNumberRepeatsWhileOldPvcExists() throws Exception {
    String first = executor().createWorkspacePvc("doks-linear3", 1);
    String again = executor().createWorkspacePvc("doks-linear3", 1);

    assertNotEquals(first, again);
    assertTrue(api.pvcExists(first));
    assertTrue(api.pvcExists(again));
  }

  @Test
  void workspacePvcNameIsValidKubernetesName() throws Exception {
    String name = executor().createWorkspacePvc("My Pipeline_v2! " + "x".repeat(80), 12);

    assertTrue(name.matches("[a-z0-9]([-a-z0-9]*[a-z0-9])?"), name);
    assertTrue(name.length() <= 63, name);
  }

  @Test
  void laterJobOnTheSameWorkspacePrefersThePreviousJobsNode() throws Exception {
    api.podsRunOn("node-a");

    executor().runJob(IMAGE, SCRIPT, "ws-pin", BUILD);
    executor().runJob(IMAGE, SCRIPT, "ws-pin", "test");

    List<FakeKubernetesApi.Request> creates = api.jobCreates();
    assertFalse(podSpec(creates.get(0)).has(AFFINITY), "the first job has no node to prefer");
    assertTrue(podSpec(creates.get(1)).has(AFFINITY), "the second job should prefer node-a");
    JsonObject term =
        podSpec(creates.get(1))
            .getAsJsonObject(AFFINITY)
            .getAsJsonObject("nodeAffinity")
            .getAsJsonArray("preferredDuringSchedulingIgnoredDuringExecution")
            .get(0)
            .getAsJsonObject();
    JsonObject field =
        term.getAsJsonObject("preference").getAsJsonArray("matchFields").get(0).getAsJsonObject();
    assertEquals("metadata.name", field.get("key").getAsString());
    assertEquals("In", field.get("operator").getAsString());
    assertEquals("node-a", field.getAsJsonArray("values").get(0).getAsString());
  }

  @Test
  void workspaceNodeIsForgottenWhenThePvcIsDeleted() throws Exception {
    api.podsRunOn("node-a");
    executor().runJob(IMAGE, SCRIPT, "ws-forget", BUILD);

    executor().deleteWorkspacePvc("ws-forget");
    executor().runJob(IMAGE, SCRIPT, "ws-forget", BUILD);

    assertFalse(podSpec(api.jobCreates().get(1)).has(AFFINITY));
  }

  @Test
  void jobWithUppercaseAndSpacesInItsNameIsCreated() throws Exception {
    executor().runJob(IMAGE, SCRIPT, "ws-odd", "Unit Tests_Fast");

    JsonObject meta = api.jobCreates().get(0).json().getAsJsonObject("metadata");
    assertEquals("cicd-job-unit-tests-fast-", meta.get("generateName").getAsString());
    assertEquals(1, api.jobDeletes().size());
  }

  @Test
  void failedJobStillLeavesItsNodeForTheNextStage() throws Exception {
    api.podsRunOn("node-b");
    api.failJobs();

    assertEquals(1, executor().runJob(IMAGE, SCRIPT, "ws-failed", BUILD));
    executor().runJob(IMAGE, SCRIPT, "ws-failed", "test");

    assertTrue(podSpec(api.jobCreates().get(1)).has(AFFINITY));
  }

  @Test
  void jobWithoutPodsLeavesNoNodeToPrefer() throws Exception {
    api.podsRunOn(null);

    executor().runJob(IMAGE, SCRIPT, "ws-nopods", BUILD);
    executor().runJob(IMAGE, SCRIPT, "ws-nopods", "test");

    assertFalse(podSpec(api.jobCreates().get(1)).has(AFFINITY));
  }
}
