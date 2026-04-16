package fteam.testutil;

/**
 * Shared YAML pipeline fixtures for the client test suite.
 */
public final class ClientPipelineFixtures {

    private ClientPipelineFixtures() { }

    /** Minimal valid pipeline that every subcommand can use as a stand-in file. */
    public static final String VALID_SINGLE_JOB = """
            pipeline:
              name: simple-pipeline
            stages:
              - build
            compile:
              stage: build
              script: echo hello
            """;

    /** Valid pipeline with a dependency between two jobs in the same stage. */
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

    /** Invalid pipeline – no stages defined. */
    public static final String INVALID_NO_STAGES = """
            pipeline:
              name: broken
            compile:
              stage: build
              script: echo hello
            """;
}
