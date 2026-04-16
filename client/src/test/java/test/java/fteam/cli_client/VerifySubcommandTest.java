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
 * Integration tests for {@link VerifySubcommand}.
 */
class VerifySubcommandTest extends SubcommandTestBase {

    @TempDir
    Path tempDir;

    private int run(String... args) {
        return new CommandLine(new VerifySubcommand()).execute(args);
    }

    // ── Default / missing path ───────────────────────────────────────

    @Test
    void noArgs_defaultPathDoesNotExist_returnsOne() {
        // Default resolves to ".pipeline/pipeline.yaml" which won't exist in the test CWD.
        assertEquals(1, run());
    }

    @Test
    void noArgs_writesDefaultPathWarning() {
        run();
        assertTrue(stdout().contains("Warning") || stdout().contains("default"),
                "Should warn about using the default path");
    }

    // ── Non-existent path ────────────────────────────────────────────

    @Test
    void nonexistentPath_returnsOne() {
        assertEquals(1, run("/no/such/file.yaml"));
    }

    @Test
    void nonexistentPath_writesErrorToStderr() {
        run("/no/such/file.yaml");
        assertTrue(stderr().contains("does not exist"), "Stderr should mention missing path");
    }

    // ── Single file ──────────────────────────────────────────────────

    @Test
    void singleYamlFile_returnsZero() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(0, run(yamlFile.toString()));
    }

    @Test
    void singleYamlFile_printsVerificationResultsHeader() throws IOException {
        Path yamlFile = tempDir.resolve("pipeline.yaml");
        Files.writeString(yamlFile, ClientPipelineFixtures.VALID_SINGLE_JOB);
        run(yamlFile.toString());
        assertTrue(stdout().contains("Verification results"),
                "Stdout should include the verification results header");
    }

    // ── Directory ────────────────────────────────────────────────────

    @Test
    void directoryWithYamlFiles_returnsZero() throws IOException {
        Files.writeString(tempDir.resolve("a.yaml"), ClientPipelineFixtures.VALID_SINGLE_JOB);
        Files.writeString(tempDir.resolve("b.yml"),  ClientPipelineFixtures.VALID_WITH_NEEDS);
        assertEquals(0, run(tempDir.toString()));
    }

    @Test
    void directoryWithYamlFiles_printsVerificationResultsForEachFile() throws IOException {
        Files.writeString(tempDir.resolve("a.yaml"), ClientPipelineFixtures.VALID_SINGLE_JOB);
        Files.writeString(tempDir.resolve("b.yaml"), ClientPipelineFixtures.VALID_WITH_NEEDS);
        run(tempDir.toString());
        String out = stdout();
        assertTrue(out.contains("a.yaml"), "Stdout should mention a.yaml");
        assertTrue(out.contains("b.yaml"), "Stdout should mention b.yaml");
    }

    @Test
    void directoryWithNoYamlFiles_returnsZero() throws IOException {
        Files.writeString(tempDir.resolve("notes.txt"), "not a pipeline");
        assertEquals(0, run(tempDir.toString()));
    }

    @Test
    void directoryWithMixedFiles_onlyProcessesYamlFiles() throws IOException {
        Files.writeString(tempDir.resolve("good.yaml"), ClientPipelineFixtures.VALID_SINGLE_JOB);
        Files.writeString(tempDir.resolve("ignore.txt"), "not yaml");
        run(tempDir.toString());
        assertTrue(stdout().contains("good.yaml"), "Stdout should mention the YAML file");
        assertTrue(!stdout().contains("ignore.txt"), "Stdout should not mention .txt files");
    }
}
