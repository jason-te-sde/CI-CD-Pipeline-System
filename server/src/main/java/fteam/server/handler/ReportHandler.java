package fteam.server.handler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import fteam.engine.DataStoreAgent;
import org.bson.Document;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class ReportHandler implements HttpHandler {

  private static final DateTimeFormatter FMT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

  @Override
  public void handle(HttpExchange exchange) throws IOException {
    if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
      writeJson(exchange, 405, "{ \"error\": \"Method Not Allowed\" }");
      return;
    }

    Map<String, String> q = parseQuery(exchange.getRequestURI().getRawQuery());
    String pipeline = q.get("pipeline");
    String runStr = q.get("run");
    String stage = q.get("stage");
    String job = q.get("job");

    if (pipeline == null || pipeline.isBlank()) {
      writeJson(exchange, 400, "{ \"error\": \"Missing required query param: pipeline\" }");
      return;
    }

    if (stage != null && runStr == null) {
      writeJson(exchange, 400, "{ \"error\": \"stage requires run\" }");
      return;
    }

    if (job != null && stage == null) {
      writeJson(exchange, 400, "{ \"error\": \"job requires stage\" }");
      return;
    }

    DataStoreAgent store = DataStoreAgent.getInstance();

    try {
      // 1) /report?pipeline=xxx
      if (runStr == null || runStr.isBlank()) {
        List<Document> runs = store.findRuns(pipeline);
        writeJson(exchange, 200, renderRunsJson(pipeline, runs));
        return;
      }

      int runNo = Integer.parseInt(runStr);
      Document runDoc = store.findRun(pipeline, runNo);
      if (runDoc == null) {
        writeJson(exchange, 404, "{ \"error\": \"Run not found\" }");
        return;
      }

      // 2) /report?pipeline=xxx&run=1
      if (stage == null || stage.isBlank()) {
        List<Document> stages = store.findStages(pipeline, runNo);
        writeJson(exchange, 200, renderRunJson(runDoc, stages));
        return;
      }

      Document stageDoc = store.findStage(pipeline, runNo, stage);
      if (stageDoc == null) {
        writeJson(exchange, 404, "{ \"error\": \"Stage not found\" }");
        return;
      }

      // 3) /report?pipeline=xxx&run=1&stage=test
      if (job == null || job.isBlank()) {
        List<Document> jobs = store.findJobs(pipeline, runNo, stage);
        writeJson(exchange, 200, renderStageJson(runDoc, stageDoc, jobs));
        return;
      }

      // 4) /report?pipeline=xxx&run=1&stage=test&job=coverage-report
      Document jobDoc = store.findJob(pipeline, runNo, stage, job);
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

  private static Map<String, String> parseQuery(String raw) {
    Map<String, String> map = new HashMap<>();
    if (raw == null || raw.isBlank()) return map;

    for (String part : raw.split("&")) {
      int idx = part.indexOf('=');
      if (idx < 0) continue;
      String k = URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8);
      String v = URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8);
      map.put(k, v);
    }
    return map;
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

  private static String nzs(String s) {
    return s == null ? "" : s;
  }

  private static String nzi(Integer i) {
    return i == null ? "0" : String.valueOf(i);
  }

  private static String nzb(Boolean b) {
    return b == null ? "false" : String.valueOf(b);
  }
}