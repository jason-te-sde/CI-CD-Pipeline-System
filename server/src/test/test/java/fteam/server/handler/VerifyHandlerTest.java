package fteam.server.handler;

import com.sun.net.httpserver.HttpServer;
import fteam.testutil.PipelineFixtures;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link VerifyHandler}.
 *
 * <p>Each test starts a real {@link com.sun.net.httpserver.HttpServer} (inherited
 * from {@link AbstractHandlerTest}), sends an actual HTTP request, and asserts on
 * the JSON response — exercising the full path through
 * {@link VerifyHandler} → {@link fteam.engine.PipelineConfig}.
 */
class VerifyHandlerTest extends AbstractHandlerTest {

    private static final String PATH = "/api/pipelines/verify";

    @Override
    protected void registerHandlers(HttpServer server) {
        server.createContext(PATH, new VerifyHandler());
    }

    // ── POST: valid YAML ─────────────────────────────────────────────

    @Test
    void post_validYaml_returns200() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_SINGLE_JOB);
        assertEquals(200, res.statusCode());
    }

    @Test
    void post_validYaml_bodyContainsValidTrue() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_SINGLE_JOB);
        // VerifyHandler serialises with spaces: { "valid": true, ... }
        assertTrue(res.body().contains("\"valid\": true"),
                "Response body: " + res.body());
    }

    @Test
    void post_validYaml_messagesArrayIsEmpty() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_SINGLE_JOB);
        assertTrue(res.body().contains("\"messages\": []"),
                "Expected empty messages array; body: " + res.body());
    }

    @Test
    void post_validYaml_twoStages_returnsValid() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_TWO_STAGES);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("\"valid\": true"));
    }

    // ── POST: invalid YAML ───────────────────────────────────────────

    @Test
    void post_invalidYaml_missingPipelineSection_returns200WithValidFalse() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_MISSING_PIPELINE_SECTION);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("\"valid\": false"),
                "Response body: " + res.body());
    }

    @Test
    void post_invalidYaml_missingPipelineSection_messagesNotEmpty() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_MISSING_PIPELINE_SECTION);
        assertFalse(res.body().contains("\"messages\": []"),
                "Expected non-empty messages; body: " + res.body());
    }

    @Test
    void post_invalidYaml_undefinedStage_containsStageNameInMessages() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_UNDEFINED_STAGE);
        assertTrue(res.body().contains("nonexistent"),
                "Response should mention the bad stage name; body: " + res.body());
    }

    @Test
    void post_invalidYaml_cycle_containsCycleMessageInBody() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_CYCLE);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("cycle"),
                "Response should mention cycle; body: " + res.body());
    }

    // ── POST: bad request ────────────────────────────────────────────

    @Test
    void post_emptyBody_returns400() throws Exception {
        HttpResponse<String> res = post(PATH, "");
        assertEquals(400, res.statusCode());
    }

    // ── GET: bad request ─────────────────────────────────────────────

    @Test
    void get_missingFileParam_returns400() throws Exception {
        HttpResponse<String> res = get(PATH);
        assertEquals(400, res.statusCode());
    }

    // ── Unsupported method ───────────────────────────────────────────

    @Test
    void delete_returns405MethodNotAllowed() throws Exception {
        HttpResponse<String> res = sendMethod("DELETE", PATH);
        assertEquals(405, res.statusCode());
    }
}
