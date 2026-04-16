package fteam.cli_client;

import fteam.testutil.ClientPipelineFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link DryrunSubcommand}.
 */
class DryrunSubcommandTest extends SubcommandTestBase {

    @TempDir
    Path tempDir;

    private int run(String... args) {
        return new CommandLine(new DryrunSubcommand()).execute(args);
    }

    // ── Validation errors ────────────────────────────────────────────

    @Test
    void noArgs_returnsOne() {
        assertEquals(1, run());
    }

    @Test
    void noArgs_writesErrorToStderr() {
        run();
        assertTrue(stderr().contains("Error"), "Stderr should contain an error message");
    }

    @Test
    void nonexistentFile_returnsOne() {
        assertEquals(1, run("/no/such/file.yaml"));
    }

    @Test
    void nonexistentFile_writesErrorToStderr() {
        run("/no/such/file.yaml");
        assertTrue(stderr().contains("does not exist"), "Stderr should mention the missing file");
    }

    @Test
    void pathIsDirectory_returnsOne() {
        assertEquals(1, run(tempDir.toString()));
    }

    @Test
    void pathIsDirectory_writesDirectoryErrorToStderr() {
        run(tempDir.toString());
        assertTrue(stderr().contains("directory"), "Stderr should say the path is a directory");
    }

    // ── Successful dispatch ──────────────────────────────────────────

    @Test
    void validYamlFile_returnsZero() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(0, run(yamlFile.toString()));
    }

    @Test
    void validYamlFile_printsDryrunResultHeader() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        run(yamlFile.toString());
        assertTrue(stdout().contains("Dryrun results"),
                "Stdout should print the dryrun result header");
    }
}
