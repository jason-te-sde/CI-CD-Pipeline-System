package fteam.server.handler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import fteam.engine.DataStoreAgent;
import org.bson.Document;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;

/**
 * Handles path-based report routes:
 *   GET /api/pipelines/{name}/runs
 *   GET /api/pipelines/{name}/runs/{runNo}
 *   GET /api/pipelines/{name}/runs/{runNo}/{stage}
 *   GET /api/pipelines/{name}/runs/{runNo}/{stage}/{job}
 *
 * Registered at "/api/pipelines/" as a catch-all; the more specific
 * contexts (verify, dryrun, run, report) take precedence via longest-prefix matching.
 */
public class PipelineRouter implements HttpHandler {

  private static final String PREFIX = "/api/pipelines/";
  private static final DateTimeFormatter FMT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

  @Override
  public void handle(HttpExchange exchange) throws IOException {
    if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
      writeJson(exchange, 405, "{ \"error\": \"Method Not Allowed\" }");
      return;
    }

    String path = exchange.getRequestURI().getPath();
    if (!path.startsWith(PREFIX)) {
      writeJson(exchange, 404, "{ \"error\": \"Not Found\" }");
      return;
    }

    // rest = "{name}/runs[/{runNo}[/{stage}[/{job}]]]"
    String[] parts = path.substring(PREFIX.length()).split("/", -1);

    // Require at least: {name} and "runs"
    if (parts.length < 2 || !"runs".equals(parts[1])) {
      writeJson(exchange, 404, "{ \"error\": \"Not Found\" }");
      return;
    }

    String pipelineName = parts[0];
    String runNo  = parts.length > 2 ? parts[2] : null;
    String stage  = parts.length > 3 ? parts[3] : null;
    String job    = parts.length > 4 ? parts[4] : null;

    if (pipelineName.isBlank()) {
      writeJson(exchange, 400, "{ \"error\": \"pipeline name is required\" }");
      return;
    }

    DataStoreAgent store = DataStoreAgent.getInstance();

    try {
      if (runNo == null || runNo.isBlank()) {
        List<Document> runs = store.findRuns(pipelineName);
        writeJson(exchange, 200, renderRunsJson(pipelineName, runs));
        return;
      }

      int runNum = Integer.parseInt(runNo);
      Document runDoc = store.findRun(pipelineName, runNum);
      if (runDoc == null) {
        writeJson(exchange, 404, "{ \"error\": \"Run not found\" }");
        return;
      }

      if (stage == null || stage.isBlank()) {
        List<Document> stages = store.findStages(pipelineName, runNum);
        writeJson(exchange, 200, renderRunJson(runDoc, stages));
        return;
      }

      Document stageDoc = store.findStage(pipelineName, runNum, stage);
      if (stageDoc == null) {
        writeJson(exchange, 404, "{ \"error\": \"Stage not found\" }");
        return;
      }

      if (job == null || job.isBlank()) {
        List<Document> jobs = store.findJobs(pipelineName, runNum, stage);
        writeJson(exchange, 200, renderStageJson(runDoc, stageDoc, jobs));
        return;
      }

      Document jobDoc = store.findJob(pipelineName, runNum, stage, job);
      if (jobDoc == null) {
        writeJson(exchange, 404, "{ \"error\": \"Job not found\" }");
        return;
      }

      writeJson(exchange, 200, renderJobJson(runDoc, stageDoc, jobDoc));

    } catch (NumberFormatException e) {
      writeJson(exchange, 400, "{ \"error\": \"run must be an integer\" }");
    } catch (Exception e) {
      writeJson(exchange, 500, "{ \"error\": " + quote("Server error: " + e.getMessage()) + " }");
    }
  }

  // ---------------- JSON renderers ----------------

  private String renderRunsJson(String pipeline, List<Document> runs) {
    StringBuilder sb = new StringBuilder();
    sb.append("{");
    sb.append("\"pipeline\":").append(quote(pipeline)).append(",");
    sb.append("\"runs\":[");
    for (int i = 0; i < runs.size(); i++) {
      Document r = runs.get(i);
      if (i > 0) sb.append(",");
      sb.append("{");
      sb.append("\"runNo\":").append(nzi(r.getInteger("runNo"))).append(",");
      sb.append("\"status\":").append(quote(nzs(r.getString("status")))).append(",");
      sb.append("\"gitRepo\":").append(quote(nzs(r.getString("gitRepo")))).append(",");
      sb.append("\"gitBranch\":").append(quote(nzs(r.getString("gitBranch")))).append(",");
      sb.append("\"gitHash\":").append(quote(nzs(r.getString("gitHash")))).append(",");
      sb.append("\"start\":").append(quote(fmtDate(r.getDate("startTime")))).append(",");
      sb.append("\"end\":").append(quote(fmtDate(r.getDate("endTime"))));
      sb.append("}");
    }
    sb.append("]}");
    return sb.toString();
  }

  private String renderRunJson(Document runDoc, List<Document> stageDocs) {
    StringBuilder sb = new StringBuilder();
    sb.append("{");
    appendRunHeader(sb, runDoc);
    sb.append(",\"stages\":[");
    for (int i = 0; i < stageDocs.size(); i++) {
      Document s = stageDocs.get(i);
      if (i > 0) sb.append(",");
      sb.append("{");
      sb.append("\"name\":").append(quote(nzs(s.getString("stage")))).append(",");
      sb.append("\"status\":").append(quote(nzs(s.getString("status")))).append(",");
      sb.append("\"start\":").append(quote(fmtDate(s.getDate("startTime")))).append(",");
      sb.append("\"end\":").append(quote(fmtDate(s.getDate("endTime"))));
      sb.append("}");
    }
    sb.append("]}");
    return sb.toString();
  }

  private String renderStageJson(Document runDoc, Document stageDoc, List<Document> jobDocs) {
    StringBuilder sb = new StringBuilder();
    sb.append("{");
    appendRunHeader(sb, runDoc);
    sb.append(",\"stage\":{");
    sb.append("\"name\":").append(quote(nzs(stageDoc.getString("stage")))).append(",");
    sb.append("\"status\":").append(quote(nzs(stageDoc.getString("status")))).append(",");
    sb.append("\"start\":").append(quote(fmtDate(stageDoc.getDate("startTime")))).append(",");
    sb.append("\"end\":").append(quote(fmtDate(stageDoc.getDate("endTime")))).append(",");
    sb.append("\"jobs\":[");
    for (int i = 0; i < jobDocs.size(); i++) {
      Document j = jobDocs.get(i);
      if (i > 0) sb.append(",");
      sb.append("{");
      sb.append("\"name\":").append(quote(nzs(j.getString("job")))).append(",");
      sb.append("\"status\":").append(quote(nzs(j.getString("status")))).append(",");
      sb.append("\"failures\":").append(nzb(j.getBoolean("failures"))).append(",");
      sb.append("\"start\":").append(quote(fmtDate(j.getDate("startTime")))).append(",");
      sb.append("\"end\":").append(quote(fmtDate(j.getDate("endTime")))).append(",");
      sb.append("\"errorMessage\":").append(quote(nzs(j.getString("errorMessage"))));
      sb.append("}");
    }
    sb.append("]}");
    sb.append("}");
    return sb.toString();
  }

  private String renderJobJson(Document runDoc, Document stageDoc, Document jobDoc) {
    StringBuilder sb = new StringBuilder();
    sb.append("{");
    appendRunHeader(sb, runDoc);
    sb.append(",\"stage\":").append(quote(nzs(stageDoc.getString("stage")))).append(",");
    sb.append("\"job\":{");
    sb.append("\"name\":").append(quote(nzs(jobDoc.getString("job")))).append(",");
    sb.append("\"status\":").append(quote(nzs(jobDoc.getString("status")))).append(",");
    sb.append("\"failures\":").append(nzb(jobDoc.getBoolean("failures"))).append(",");
    sb.append("\"start\":").append(quote(fmtDate(jobDoc.getDate("startTime")))).append(",");
    sb.append("\"end\":").append(quote(fmtDate(jobDoc.getDate("endTime")))).append(",");
    sb.append("\"errorMessage\":").append(quote(nzs(jobDoc.getString("errorMessage"))));
    sb.append("}");
    sb.append("}");
    return sb.toString();
  }

  private void appendRunHeader(StringBuilder sb, Document runDoc) {
    sb.append("\"pipeline\":").append(quote(nzs(runDoc.getString("pipeline")))).append(",");
    sb.append("\"runNo\":").append(nzi(runDoc.getInteger("runNo"))).append(",");
    sb.append("\"status\":").append(quote(nzs(runDoc.getString("status")))).append(",");
    sb.append("\"traceId\":").append(quote(nzs(runDoc.getString("traceId")))).append(",");
    sb.append("\"start\":").append(quote(fmtDate(runDoc.getDate("startTime")))).append(",");
    sb.append("\"end\":").append(quote(fmtDate(runDoc.getDate("endTime"))));
  }

  // ---------------- helpers ----------------

  private static void writeJson(HttpExchange ex, int code, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    ex.sendResponseHeaders(code, bytes.length);
    ex.getResponseBody().write(bytes);
    ex.close();
  }

  private static String quote(String s) {
    if (s == null) return "null";
    return "\"" + s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r") + "\"";
  }

  private static String fmtDate(Date d) {
    if (d == null) return "";
    OffsetDateTime odt = d.toInstant().atZone(ZoneId.systemDefault()).toOffsetDateTime();
    return FMT.format(odt);
  }

  private static String nzs(String s) { return s == null ? "" : s; }
  private static String nzi(Integer i) { return i == null ? "0" : String.valueOf(i); }
  private static String nzb(Boolean b) { return b == null ? "false" : String.valueOf(b); }
}