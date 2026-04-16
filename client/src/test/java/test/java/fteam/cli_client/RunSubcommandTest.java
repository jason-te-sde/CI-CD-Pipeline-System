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
 * Integration tests for {@link RunSubcommand}.
 */
class RunSubcommandTest extends SubcommandTestBase {

    @TempDir
    Path tempDir;

    private int run(String... args) {
        return new CommandLine(new RunSubcommand()).execute(args);
    }

    // ── Validation errors ────────────────────────────────────────────

    @Test
    void noFileAndNoName_returnsOne() {
        assertEquals(1, run());
    }

    @Test
    void noFileAndNoName_writesErrorToStderr() {
        run();
        assertTrue(stderr().contains("pipeline file must be provided"),
                "Stderr should mention the missing pipeline file");
    }

    @Test
    void bothFileAndName_returnsOne() throws IOException {
        Path yamlFile = tempDir.resolve("pipe.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(1, run("--file", yamlFile.toString(), "--name", "pipe"));
    }

    @Test
    void bothFileAndName_writesErrorToStderr() throws IOException {
        Path yamlFile = tempDir.resolve("pipe.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        run("--file", yamlFile.toString(), "--name", "pipe");
        assertTrue(stderr().contains("either"), "Stderr should say to provide either --name or --file");
    }

    @Test
    void fileDoesNotExist_returnsOne() {
        assertEquals(1, run("--file", "/no/such/pipeline.yaml"));
    }

    @Test
    void fileDoesNotExist_writesErrorToStderr() {
        run("--file", "/no/such/pipeline.yaml");
        assertTrue(stderr().contains("does not exist") || stderr().contains("cannot be read"),
                "Stderr should mention the missing file");
    }

    @Test
    void namedPipelineDoesNotExist_returnsOne() {
        assertEquals(1, run("--name", "nonexistent-pipeline"));
    }

    // ── Successful dispatch ──────────────────────────────────────────

    @Test
    void fileOption_existingFile_returnsZero() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(0, run("--file", yamlFile.toString(), "--repo", tempDir.toString()));
    }

    @Test
    void fileOption_defaultRepoIsCurrentDirectory() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        // No --repo provided; the command should default to "." and still reach RequestAgent
        assertEquals(0, run("--file", yamlFile.toString()));
    }

    @Test
    void fileOption_customBranchAndCommit_returnsZero() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(0, run("--file", yamlFile.toString(),
                "--repo", tempDir.toString(),
                "--branch", "dev",
                "--commit", "abc123"));
    }
}
