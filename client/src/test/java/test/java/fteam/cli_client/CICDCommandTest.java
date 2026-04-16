package fteam.cli_client;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link CICDCommand}.
 * Exercises the top-level command via picocli's {@link CommandLine}.
 */
class CICDCommandTest extends SubcommandTestBase {

    @Test
    void noArgs_printsUsageAndReturnsZero() {
        int code = new CommandLine(new CICDCommand()).execute();
        assertEquals(0, code);
        assertTrue(stdout().contains("cicd"), "Usage should mention the command name");
    }

    @Test
    void helpFlag_returnsZero() {
        int code = new CommandLine(new CICDCommand()).execute("--help");
        assertEquals(0, code);
    }

    @Test
    void versionFlag_returnsZero() {
        int code = new CommandLine(new CICDCommand()).execute("--version");
        assertEquals(0, code);
    }

    @Test
    void unknownSubcommand_returnsNonZero() {
        int code = new CommandLine(new CICDCommand()).execute("not-a-real-subcommand");
        assertTrue(code != 0, "Unknown subcommand should return a non-zero exit code");
    }

    @Test
    void verifySubcommandIsRegistered() {
        // picocli returns exit code 1 when the subcommand itself returns 1 (missing file),
        // confirming the subcommand was found and dispatched.
        int code = new CommandLine(new CICDCommand()).execute("verify", "nonexistent.yaml");
        assertEquals(1, code);
    }

    @Test
    void dryrunSubcommandIsRegistered() {
        int code = new CommandLine(new CICDCommand()).execute("dryrun", "nonexistent.yaml");
        assertEquals(1, code);
    }

    @Test
    void runSubcommandIsRegistered() {
        // No --name or --file → error exit code 1
        int code = new CommandLine(new CICDCommand()).execute("run");
        assertEquals(1, code);
    }

    @Test
    void reportSubcommandIsRegistered() {
        // No --pipeline → error exit code 1
        int code = new CommandLine(new CICDCommand()).execute("report");
        assertEquals(1, code);
    }
}
