package fteam.engine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link Job}: covers YAML-based construction,
 * field mapping, default values, and status initialisation.
 */
class JobTest {

    // ── Helpers ──────────────────────────────────────────────────────

    /** Build a raw job-map the same way PipelineConfig does before calling fromYaml. */
    private Map<String, Object> jobMap(String stage, String image,
                                       Object script, Object needs, Object failures) {
        Map<String, Object> m = new HashMap<>();
        m.put("stage", stage);
        if (image != null)    { m.put("image",    image);    }
        if (script != null)   { m.put("script",   script);   }
        if (needs != null)    { m.put("needs",    needs);    }
        if (failures != null) { m.put("failures", failures); }
        return m;
    }

    // ── Name & stage ─────────────────────────────────────────────────

    @Test
    void fromYaml_nameIsMapped() {
        Job job = Job.fromYaml("my-job", jobMap("build", "alpine", "echo hi", null, null));
        assertEquals("my-job", job.getName());
    }

    @Test
    void fromYaml_stageIsMapped() {
        Job job = Job.fromYaml("deploy-job", jobMap("deploy", "alpine", "echo go", null, null));
        assertEquals("deploy", job.getStage());
    }

    // ── Image ────────────────────────────────────────────────────────

    @Test
    void fromYaml_imageIsMapped() {
        Job job = Job.fromYaml("build-job", jobMap("build", "gradle:jdk21", "gradle build", null, null));
        assertEquals("gradle:jdk21", job.getImage());
    }

    @Test
    void fromYaml_noImage_imageIsNull() {
        Job job = Job.fromYaml("no-image-job", jobMap("build", null, "echo hi", null, null));
        assertNull(job.getImage());
    }

    // ── Script ───────────────────────────────────────────────────────

    @Test
    void fromYaml_singleStringScript_storedAsSingleElementList() {
        Job job = Job.fromYaml("my-job", jobMap("build", "alpine", "echo hello", null, null));
        assertEquals(List.of("echo hello"), job.getScripts());
    }

    @Test
    void fromYaml_listScript_storedInOrder() {
        Job job = Job.fromYaml("build-job",
                jobMap("build", "alpine", List.of("echo a", "echo b", "echo c"), null, null));
        assertEquals(List.of("echo a", "echo b", "echo c"), job.getScripts());
    }

    // ── Needs ────────────────────────────────────────────────────────

    @Test
    void fromYaml_withNeeds_needsListContainsAllEntries() {
        Job job = Job.fromYaml("test-job",
                jobMap("test", "alpine", "echo test", List.of("compile", "lint"), null));
        assertEquals(List.of("compile", "lint"), job.getNeeds());
    }

    @Test
    void fromYaml_noNeeds_needsListIsEmpty() {
        Job job = Job.fromYaml("build-job", jobMap("build", "alpine", "echo build", null, null));
        assertTrue(job.getNeeds().isEmpty());
    }

    // ── Failures flag ────────────────────────────────────────────────

    @Test
    void fromYaml_failuresTrue_isFailureAllowed() {
        Job job = Job.fromYaml("flakey-job",
                jobMap("test", "alpine", "exit 1", null, Boolean.TRUE));
        assertTrue(job.isFailureAllowed());
    }

    @Test
    void fromYaml_failuresFalse_isFailureNotAllowed() {
        Job job = Job.fromYaml("strict-job",
                jobMap("test", "alpine", "echo ok", null, Boolean.FALSE));
        assertFalse(job.isFailureAllowed());
    }

    @Test
    void fromYaml_failuresAbsent_defaultsToNotAllowed() {
        Job job = Job.fromYaml("default-job", jobMap("test", "alpine", "echo ok", null, null));
        assertFalse(job.isFailureAllowed());
    }

    @Test
    void fromYaml_nonBooleanFailures_throwsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class, () ->
                Job.fromYaml("bad-job", jobMap("test", "alpine", "echo ok", null, "yes")));
    }

    // ── Initial status ───────────────────────────────────────────────

    @Test
    void freshJob_statusIsPending() {
        Job job = Job.fromYaml("my-job", jobMap("build", "alpine", "echo hi", null, null));
        assertEquals(Job.JobStatus.PENDING, job.getStatus());
    }

    @Test
    void freshJob_isNotCompleted() {
        Job job = Job.fromYaml("my-job", jobMap("build", "alpine", "echo hi", null, null));
        assertFalse(job.isCompleted());
    }
}
