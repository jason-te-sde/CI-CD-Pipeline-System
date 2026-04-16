package fteam.cli_client;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base class for all subcommand tests.
 *
 * <p>Redirects {@link System#out} and {@link System#err} to in-memory buffers
 * before each test so that CLI output does not pollute the test runner log.
 * The original streams are restored after every test.
 */
abstract class SubcommandTestBase {

    protected ByteArrayOutputStream outBuf;
    protected ByteArrayOutputStream errBuf;

    private PrintStream savedOut;
    private PrintStream savedErr;

    @BeforeEach
    void captureOutput() {
        savedOut = System.out;
        savedErr = System.err;
        outBuf = new ByteArrayOutputStream();
        errBuf = new ByteArrayOutputStream();
        System.setOut(new PrintStream(outBuf));
        System.setErr(new PrintStream(errBuf));
    }

    @AfterEach
    void restoreOutput() {
        System.setOut(savedOut);
        System.setErr(savedErr);
    }

    /** Convenience: captured stdout as a String. */
    protected String stdout() {
        return outBuf.toString();
    }

    /** Convenience: captured stderr as a String. */
    protected String stderr() {
        return errBuf.toString();
    }
}
