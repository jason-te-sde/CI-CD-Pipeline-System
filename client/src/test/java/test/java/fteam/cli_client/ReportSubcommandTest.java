package fteam.cli_client;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link ReportSubcommand}.
 * Covers all validation branches and the successful dispatch to {@link RequestAgent}.
 */
class ReportSubcommandTest extends SubcommandTestBase {

    private int run(String... args) {
        return new CommandLine(new ReportSubcommand()).execute(args);
    }

    // ── Validation errors ────────────────────────────────────────────

    @Test
    void noPipelineOption_returnsOne() {
        assertEquals(1, run());
    }

    @Test
    void noPipelineOption_writesErrorToStderr() {
        run();
        assertTrue(stderr().contains("--pipeline"), "Stderr should mention --pipeline");
    }

    @Test
    void stageWithoutRun_returnsOne() {
        assertEquals(1, run("--pipeline", "my-pipe", "--stage", "build"));
    }

    @Test
    void stageWithoutRun_writesErrorToStderr() {
        run("--pipeline", "my-pipe", "--stage", "build");
        assertTrue(stderr().contains("--run"), "Stderr should mention --run");
    }

    @Test
    void jobWithoutStage_returnsOne() {
        assertEquals(1, run("--pipeline", "my-pipe", "--run", "1", "--job", "compile"));
    }

    @Test
    void jobWithoutStage_writesErrorToStderr() {
        run("--pipeline", "my-pipe", "--run", "1", "--job", "compile");
        assertTrue(stderr().contains("--stage"), "Stderr should mention --stage");
    }

    @Test
    void runNotAnInteger_returnsOne() {
        assertEquals(1, run("--pipeline", "my-pipe", "--run", "abc"));
    }

    @Test
    void runNotAnInteger_writesErrorToStderr() {
        run("--pipeline", "my-pipe", "--run", "abc");
        assertTrue(stderr().contains("integer"), "Stderr should mention integer requirement");
    }

    // ── Successful dispatch (RequestAgent may fail to connect, but exit code is 0) ──

    @Test
    void pipelineOnly_returnsZero() {
        assertEquals(0, run("--pipeline", "my-pipeline"));
    }

    @Test
    void pipelineAndRun_returnsZero() {
        assertEquals(0, run("--pipeline", "my-pipeline", "--run", "42"));
    }

    @Test
    void pipelineRunAndStage_returnsZero() {
        assertEquals(0, run("--pipeline", "my-pipeline", "--run", "1", "--stage", "build"));
    }

    @Test
    void pipelineRunStageAndJob_returnsZero() {
        assertEquals(0, run("--pipeline", "my-pipeline", "--run", "1",
                "--stage", "build", "--job", "compile"));
    }
}
