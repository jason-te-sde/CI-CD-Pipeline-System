package fteam.cli_client;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link RequestAgent}.
 *
 * <p>A minimal {@link HttpServer} is started on port 8080 (the default
 * {@code CICD_SERVER_URL} host) before the test class runs. Each request is
 * recorded so tests can assert on the URL path and method; a fixed
 * {@code {"ok":true}} JSON body is returned for every request.
 */
class RequestAgentTest {

    private static HttpServer testServer;
    private static final AtomicReference<String> LAST_PATH   = new AtomicReference<>("");
    private static final AtomicReference<String> LAST_METHOD = new AtomicReference<>("");
    private static final AtomicReference<String> LAST_BODY   = new AtomicReference<>("");
    private static final byte[] RESPONSE = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);

    @BeforeAll
    static void startTestServer() throws IOException {
        testServer = HttpServer.create(new InetSocketAddress(8080), 0);
        testServer.createContext("/", exchange -> {
            LAST_PATH.set(exchange.getRequestURI().toString());
            LAST_METHOD.set(exchange.getRequestMethod());
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            LAST_BODY.set(new String(bodyBytes, StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, RESPONSE.length);
            exchange.getResponseBody().write(RESPONSE);
            exchange.close();
        });
        testServer.setExecutor(Executors.newSingleThreadExecutor());
        testServer.start();
    }

    @AfterAll
    static void stopTestServer() {
        testServer.stop(0);
    }

    @BeforeEach
    void clearMessages() {
        RequestAgent.MESSAGES.clear();
    }

    // ── requestVerifyWorker ──────────────────────────────────────────

    @Test
    void requestVerifyWorker_populatesMessages() {
        RequestAgent.requestVerifyWorker("/some/pipeline.yaml");
        assertFalse(RequestAgent.MESSAGES.isEmpty(),
                "MESSAGES should contain the server response");
    }

    @Test
    void requestVerifyWorker_callsVerifyEndpoint() {
        RequestAgent.requestVerifyWorker("/some/pipeline.yaml");
        assertTrue(LAST_PATH.get().contains("/api/pipelines/verify"),
                "Request path should contain the verify endpoint; got: " + LAST_PATH.get());
    }

    @Test
    void requestVerifyWorker_usesGetMethod() {
        RequestAgent.requestVerifyWorker("/some/pipeline.yaml");
        assertTrue("GET".equalsIgnoreCase(LAST_METHOD.get()));
    }

    @Test
    void requestVerifyWorker_encodesFilePathInQuery() {
        RequestAgent.requestVerifyWorker("/my pipeline/pipe.yaml");
        assertTrue(LAST_PATH.get().contains("file="),
                "URL should contain a 'file' query parameter; got: " + LAST_PATH.get());
    }

    // ── postVerifyWorker ─────────────────────────────────────────────

    @Test
    void postVerifyWorker_populatesMessages() {
        RequestAgent.postVerifyWorker("pipeline:\n  name: test\n");
        assertFalse(RequestAgent.MESSAGES.isEmpty());
    }

    @Test
    void postVerifyWorker_callsVerifyEndpointWithPost() {
        RequestAgent.postVerifyWorker("yaml-content");
        assertTrue(LAST_PATH.get().contains("/api/pipelines/verify"));
        assertTrue("POST".equalsIgnoreCase(LAST_METHOD.get()));
    }

    @Test
    void postVerifyWorker_sendsBodyToServer() {
        RequestAgent.postVerifyWorker("my-yaml-payload");
        assertTrue(LAST_BODY.get().contains("my-yaml-payload"),
                "Request body should contain the YAML content");
    }

    // ── requestDryrunWorker ──────────────────────────────────────────

    @Test
    void requestDryrunWorker_callsDryrunEndpoint() {
        RequestAgent.requestDryrunWorker("/pipeline.yaml");
        assertTrue(LAST_PATH.get().contains("/api/pipelines/dryrun"));
        assertTrue("GET".equalsIgnoreCase(LAST_METHOD.get()));
    }

    // ── postDryrunWorker ─────────────────────────────────────────────

    @Test
    void postDryrunWorker_callsDryrunEndpointWithPost() {
        RequestAgent.postDryrunWorker("yaml-content");
        assertTrue(LAST_PATH.get().contains("/api/pipelines/dryrun"));
        assertTrue("POST".equalsIgnoreCase(LAST_METHOD.get()));
    }

    // ── requestRunWorker ─────────────────────────────────────────────

    @Test
    void requestRunWorker_callsRunEndpointWithAllParams() {
        RequestAgent.requestRunWorker("/pipe.yaml", "/repo", "main", "abc123");
        String path = LAST_PATH.get();
        assertTrue(path.contains("/api/pipelines/run"), "Path should hit the run endpoint");
        assertTrue(path.contains("repo="),    "URL should include repo param");
        assertTrue(path.contains("branch="),  "URL should include branch param");
        assertTrue(path.contains("commit="),  "URL should include commit param");
    }

    // ── postRunWorker ────────────────────────────────────────────────

    @Test
    void postRunWorker_callsRunEndpointWithPost() {
        RequestAgent.postRunWorker("yaml", "/repo", "main", "latest");
        assertTrue(LAST_PATH.get().contains("/api/pipelines/run"));
        assertTrue("POST".equalsIgnoreCase(LAST_METHOD.get()));
    }

    // ── requestReportWorker ──────────────────────────────────────────

    @Test
    void requestReportWorker_pipelineOnly_pathContainsPipelineName() {
        RequestAgent.requestReportWorker("my-pipeline", null, null, null);
        assertTrue(LAST_PATH.get().contains("my-pipeline"),
                "URL should include the pipeline name; got: " + LAST_PATH.get());
    }

    @Test
    void requestReportWorker_withRunNo_urlContainsRun() {
        RequestAgent.requestReportWorker("pipe", "7", null, null);
        assertTrue(LAST_PATH.get().contains("run=7"),
                "URL should include run=7; got: " + LAST_PATH.get());
    }

    @Test
    void requestReportWorker_withAllParams_urlContainsAllParams() {
        RequestAgent.requestReportWorker("pipe", "3", "build", "compile");
        String path = LAST_PATH.get();
        assertTrue(path.contains("run=3"),      "URL should include run param");
        assertTrue(path.contains("stage="),     "URL should include stage param");
        assertTrue(path.contains("job="),       "URL should include job param");
    }

    @Test
    void requestReportWorker_nullRunNo_urlOmitsRunParam() {
        RequestAgent.requestReportWorker("pipe", null, null, null);
        assertFalse(LAST_PATH.get().contains("run="),
                "URL should not include run= when runNo is null");
    }

    @Test
    void requestReportWorker_blankRunNo_urlOmitsRunParam() {
        RequestAgent.requestReportWorker("pipe", "  ", null, null);
        assertFalse(LAST_PATH.get().contains("run="),
                "URL should not include run= when runNo is blank");
    }

    // ── getReportByPath ──────────────────────────────────────────────

    @Test
    void getReportByPath_pipelineOnly_urlEndsWithRuns() {
        RequestAgent.getReportByPath("my-pipeline", null, null, null);
        assertTrue(LAST_PATH.get().contains("runs"),
                "URL should end with /runs for pipeline-only query; got: " + LAST_PATH.get());
    }

    @Test
    void getReportByPath_withRunNo_urlContainsRunNo() {
        RequestAgent.getReportByPath("pipe", "5", null, null);
        assertTrue(LAST_PATH.get().contains("/5"),
                "URL should contain the run number as a path segment; got: " + LAST_PATH.get());
    }

    @Test
    void getReportByPath_withAllParams_urlContainsAllSegments() {
        RequestAgent.getReportByPath("pipe", "2", "build", "compile");
        String path = LAST_PATH.get();
        assertTrue(path.contains("/2"),       "URL should contain run segment");
        assertTrue(path.contains("build"),    "URL should contain stage segment");
        assertTrue(path.contains("compile"),  "URL should contain job segment");
    }

    @Test
    void getReportByPath_nullStage_urlOmitsStageSegment() {
        RequestAgent.getReportByPath("pipe", "1", null, null);
        // Path should only go up to the run number, not further
        String path = LAST_PATH.get();
        assertFalse(path.endsWith("/null"), "URL should not append literal 'null'");
    }
}
