package fteam.testutil;

/**
 * Shared YAML pipeline fixtures used across all test classes.
 * All strings are inline YAML so tests remain self-contained.
 */
public final class PipelineFixtures {

    private PipelineFixtures() { }

    // ── Valid pipelines ──────────────────────────────────────────────

    /** Minimal valid pipeline: one stage, one job, no image or needs. */
    public static final String VALID_SINGLE_JOB = """
            pipeline:
              name: simple-pipeline
            stages:
              - build
            compile:
              stage: build
              script: echo hello
            """;

    /** Valid pipeline that includes an optional description. */
    public static final String VALID_WITH_DESCRIPTION = """
            pipeline:
              name: described-pipeline
              description: A pipeline with a description
            stages:
              - build
            compile:
              stage: build
              script: echo hello
            """;

    /** Valid pipeline with two sequential stages and one job each. */
    public static final String VALID_TWO_STAGES = """
            pipeline:
              name: two-stage-pipeline
            stages:
              - build
              - test
            compile:
              stage: build
              script: echo compile
            run-tests:
              stage: test
              script: echo test
            """;

    /**
     * Valid pipeline where integration-test needs unit-test within the same stage.
     * Verifies that the execution sequence respects intra-stage ordering.
     */
    public static final String VALID_WITH_NEEDS = """
            pipeline:
              name: needs-pipeline
            stages:
              - test
            unit-test:
              stage: test
              script: echo unit
            integration-test:
              stage: test
              needs:
                - unit-test
              script: echo integration
            """;

    /** Valid pipeline where one job declares failures: true (allowed failure). */
    public static final String VALID_WITH_ALLOWED_FAILURE = """
            pipeline:
              name: failure-pipeline
            stages:
              - test
            flakey-job:
              stage: test
              script: exit 1
              failures: true
            """;

    // ── Invalid pipelines ────────────────────────────────────────────

    /** Missing the top-level `pipeline:` section entirely. */
    public static final String INVALID_MISSING_PIPELINE_SECTION = """
            stages:
              - build
            compile:
              stage: build
              script: echo hello
            """;

    /** Has a pipeline section but no `stages:` key at all. */
    public static final String INVALID_MISSING_STAGES = """
            pipeline:
              name: no-stages
            compile:
              stage: build
              script: echo hello
            """;

    /** Stages list is present but empty. */
    public static final String INVALID_EMPTY_STAGES = """
            pipeline:
              name: empty-stages
            stages: []
            compile:
              stage: build
              script: echo hello
            """;

    /** Job references a stage name that is not listed in stages. */
    public static final String INVALID_UNDEFINED_STAGE = """
            pipeline:
              name: bad-stage
            stages:
              - build
            compile:
              stage: nonexistent
              script: echo hello
            """;

    /** Two jobs within the same stage that depend on each other (A→B→A). */
    public static final String INVALID_CYCLE = """
            pipeline:
              name: cyclic
            stages:
              - build
            job-a:
              stage: build
              needs:
                - job-b
              script: echo a
            job-b:
              stage: build
              needs:
                - job-a
              script: echo b
            """;

    /** A job's `needs` list references a job that does not exist in the stage. */
    public static final String INVALID_UNKNOWN_NEED = """
            pipeline:
              name: bad-need
            stages:
              - test
            unit-test:
              stage: test
              needs:
                - nonexistent-job
              script: echo test
            """;

    /** Completely empty input. */
    public static final String INVALID_EMPTY_YAML = "";
}
