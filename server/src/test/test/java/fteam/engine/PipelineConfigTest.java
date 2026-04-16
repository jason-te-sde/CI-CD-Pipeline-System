package fteam.engine;

import fteam.testutil.PipelineFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link PipelineConfig}: covers YAML parsing,
 * semantic validation, and execution-sequence construction end-to-end.
 */
class PipelineConfigTest {

    // ── Valid: parsing ───────────────────────────────────────────────

    @Test
    void validMinimalPipeline_isValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_SINGLE_JOB);
        assertTrue(cfg.isvalidConfig());
        assertTrue(cfg.getVerificationMsg().isEmpty());
    }

    @Test
    void validPipeline_nameIsParsed() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_SINGLE_JOB);
        assertEquals("simple-pipeline", cfg.getName());
    }

    @Test
    void validPipeline_noDescription_descriptionIsNull() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_SINGLE_JOB);
        assertNull(cfg.getDescription());
    }

    @Test
    void validPipeline_withDescription_descriptionIsParsed() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_WITH_DESCRIPTION);
        assertEquals("A pipeline with a description", cfg.getDescription());
    }

    @Test
    void validPipeline_stagesInOrderAreCorrect() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_TWO_STAGES);
        assertEquals(List.of("build", "test"), cfg.getStagesInOrder());
    }

    @Test
    void validPipeline_jobsListIsNotEmpty() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_TWO_STAGES);
        assertNotNull(cfg.getJobs());
        assertEquals(2, cfg.getJobs().size());
    }

    // ── Valid: execution sequence ────────────────────────────────────

    @Test
    void validPipeline_executionSequenceContainsAllJobs() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_TWO_STAGES);
        assertEquals(2, cfg.getExcutionSequence().size());
    }

    @Test
    void validPipeline_withNeeds_executionSequenceRespectsOrdering() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_WITH_NEEDS);
        List<Job> seq = cfg.getExcutionSequence();
        assertEquals(2, seq.size());
        int unitIdx = indexOfJob(seq, "unit-test");
        int integIdx = indexOfJob(seq, "integration-test");
        assertTrue(unitIdx < integIdx,
                "unit-test must appear before integration-test in the execution sequence");
    }

    @Test
    void validPipeline_allowedFailureJob_hasFailuresFlagSet() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.VALID_WITH_ALLOWED_FAILURE);
        assertTrue(cfg.isvalidConfig());
        Job job = cfg.getExcutionSequence().get(0);
        assertTrue(job.isFailureAllowed());
    }

    // ── Invalid: structural errors ───────────────────────────────────

    @Test
    void invalidPipeline_missingPipelineSection_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_MISSING_PIPELINE_SECTION);
        assertFalse(cfg.isvalidConfig());
        assertFalse(cfg.getVerificationMsg().isEmpty());
    }

    @Test
    void invalidPipeline_missingStages_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_MISSING_STAGES);
        assertFalse(cfg.isvalidConfig());
        assertFalse(cfg.getVerificationMsg().isEmpty());
    }

    @Test
    void invalidPipeline_emptyStagesList_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_EMPTY_STAGES);
        assertFalse(cfg.isvalidConfig());
    }

    @Test
    void invalidPipeline_emptyYaml_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_EMPTY_YAML);
        assertFalse(cfg.isvalidConfig());
        assertFalse(cfg.getVerificationMsg().isEmpty());
    }

    // ── Invalid: semantic errors ─────────────────────────────────────

    @Test
    void invalidPipeline_undefinedStage_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_UNDEFINED_STAGE);
        assertFalse(cfg.isvalidConfig());
        assertTrue(cfg.getVerificationMsg().stream()
                .anyMatch(m -> m.contains("nonexistent")),
                "Error message should mention the undefined stage name");
    }

    @Test
    void invalidPipeline_cyclicDependency_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_CYCLE);
        assertFalse(cfg.isvalidConfig());
        assertTrue(cfg.getVerificationMsg().stream()
                .anyMatch(m -> m.contains("cycle")),
                "Error message should mention cycle detection");
    }

    @Test
    void invalidPipeline_unknownNeed_isNotValid() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_UNKNOWN_NEED);
        assertFalse(cfg.isvalidConfig());
        assertTrue(cfg.getVerificationMsg().stream()
                .anyMatch(m -> m.contains("nonexistent-job")),
                "Error message should name the missing dependency");
    }

    // ── Invalid: execution sequence is cleared on error ──────────────

    @Test
    void invalidPipeline_executionSequenceIsEmpty() {
        PipelineConfig cfg = PipelineConfig.fromYamlString(PipelineFixtures.INVALID_MISSING_PIPELINE_SECTION);
        assertTrue(cfg.getExcutionSequence().isEmpty());
    }

    // ── Helper ──────────────────────────────────────────────────────

    private int indexOfJob(List<Job> jobs, String name) {
        for (int i = 0; i < jobs.size(); i++) {
            if (jobs.get(i).getName().equals(name)) {
                return i;
            }
        }
        return -1;
    }
}
