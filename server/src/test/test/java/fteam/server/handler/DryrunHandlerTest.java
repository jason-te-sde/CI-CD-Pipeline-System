package fteam.server.handler;

import com.sun.net.httpserver.HttpServer;
import fteam.testutil.PipelineFixtures;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link DryrunHandler}.
 *
 * <p>Each test starts a real {@link com.sun.net.httpserver.HttpServer} (inherited
 * from {@link AbstractHandlerTest}), sends an actual HTTP request, and asserts on
 * the JSON response — exercising the full path through
 * {@link DryrunHandler} → {@link fteam.engine.PipelineConfig}.
 */
class DryrunHandlerTest extends AbstractHandlerTest {

    private static final String PATH = "/api/pipelines/dryrun";

    @Override
    protected void registerHandlers(HttpServer server) {
        server.createContext(PATH, new DryrunHandler());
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
        // DryrunHandler serialises without spaces: {"valid":true,...}
        assertTrue(res.body().contains("\"valid\":true"),
                "Response body: " + res.body());
    }

    @Test
    void post_validYaml_responseContainsPlanArray() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_SINGLE_JOB);
        assertTrue(res.body().contains("\"plan\""),
                "Response should include a plan array; body: " + res.body());
    }

    @Test
    void post_validYaml_planContainsJobAndStageNames() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_SINGLE_JOB);
        String body = res.body();
        assertTrue(body.contains("\"job\":\"compile\""),
                "Plan should list the job name; body: " + body);
        assertTrue(body.contains("\"stage\":\"build\""),
                "Plan should list the stage name; body: " + body);
    }

    @Test
    void post_validYaml_withNeeds_planRespectsExecutionOrder() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_WITH_NEEDS);
        String body = res.body();
        int unitIdx  = body.indexOf("\"unit-test\"");
        int integIdx = body.indexOf("\"integration-test\"");
        assertTrue(unitIdx < integIdx,
                "unit-test must appear before integration-test in plan; body: " + body);
    }

    @Test
    void post_validYaml_twoStages_planContainsBothJobs() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.VALID_TWO_STAGES);
        String body = res.body();
        assertTrue(body.contains("\"compile\"") && body.contains("\"run-tests\""),
                "Both jobs should appear in the plan; body: " + body);
    }

    // ── POST: invalid YAML ───────────────────────────────────────────

    @Test
    void post_invalidYaml_missingStages_returns200WithValidFalse() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_MISSING_STAGES);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("\"valid\":false"),
                "Response body: " + res.body());
    }

    @Test
    void post_invalidYaml_undefinedStage_messagesNotEmpty() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_UNDEFINED_STAGE);
        String body = res.body();
        assertTrue(body.contains("\"messages\""),
                "Response should include a messages field; body: " + body);
        assertFalse(body.contains("\"messages\":[]"),
                "Messages array must not be empty; body: " + body);
    }

    @Test
    void post_invalidYaml_cycle_containsCycleMessageInBody() throws Exception {
        HttpResponse<String> res = post(PATH, PipelineFixtures.INVALID_CYCLE);
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("cycle"),
                "Response should mention cycle detection; body: " + res.body());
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
