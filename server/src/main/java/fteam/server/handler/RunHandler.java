package fteam.server.handler;

import fteam.engine.WorkerManager;
import fteam.engine.git.GitUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.io.File;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import fteam.engine.PipelineConfig;
import java.util.List;

public class RunHandler implements HttpHandler {

  private static final Logger logger = LoggerFactory.getLogger(RunHandler.class);
  private final WorkerManager wm;

  public RunHandler(WorkerManager wm) {
    this.wm = wm;
  }
  private static String toJsonArray(List<String> messages) {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < messages.size(); i++) {
      if (i > 0) sb.append(",");
      sb.append("\"").append(escape(messages.get(i))).append("\"");
    }
    sb.append("]");
    return sb.toString();
  }

  private static String escape(String s) {
    return s == null ? "" : s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r");
  }

  @Override
  public void handle(HttpExchange exchange) throws IOException {
    String method = exchange.getRequestMethod();

    if ("POST".equalsIgnoreCase(method)) {
      handlePost(exchange);
    } else if ("GET".equalsIgnoreCase(method)) {
      handleGet(exchange);
    } else {
      writeJson(exchange, 405, "{ \"error\": \"Method Not Allowed\" }");
    }
  }

  private void handlePost(HttpExchange exchange) throws IOException {
    String query = exchange.getRequestURI().getQuery();
    String repo = getQueryParam(query, "repo");
    String branch = getQueryParam(query, "branch");
    String commit = getQueryParam(query, "commit");

    if (branch == null || branch.isEmpty()) branch = "main";
    if (commit == null || commit.isEmpty()) commit = "latest";

    // In k8s mode, repo is not required (jobs run in PVC workspace)
    if (!fteam.engine.KubernetesJobExecutor.isInCluster()) {
      if (repo == null || repo.isEmpty()) {
        writeJson(exchange, 400, "{ \"error\": \"missing query param: repo\" }");
        return;
      }
    } else {
      if (repo == null) repo = "";
    }

    String yamlContent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    if (yamlContent.isBlank()) {
      writeJson(exchange, 400, "{ \"error\": \"request body is empty\" }");
      return;
    }

    executeRun(exchange, yamlContent, repo, branch, commit);
  }

  private void handleGet(HttpExchange exchange) throws IOException {
    String query = exchange.getRequestURI().getQuery();
    logger.info("RUN query={}", query);

    String file = getQueryParam(query, "file");
    String repo = getQueryParam(query, "repo");
    String branch = getQueryParam(query, "branch");
    String commit = getQueryParam(query, "commit");

    if (branch == null || branch.isEmpty()) branch = "main";
    if (commit == null || commit.isEmpty()) commit = "latest";

    if (file == null || file.isEmpty()) {
      writeJson(exchange, 400, "{ \"error\": \"missing query param: file\" }");
      return;
    }
    if (repo == null || repo.isEmpty()) {
      writeJson(exchange, 400, "{ \"error\": \"missing query param: repo\" }");
      return;
    }

    executeRun(exchange, file, repo, branch, commit);
  }

  private void executeRun(HttpExchange exchange, String content,
      String repo, String branch, String commit) throws IOException {
    // Local mode: validate git branch/commit
    if (!fteam.engine.KubernetesJobExecutor.isInCluster()) {
      try {
        String currentBranch = GitUtil.currentBranch(new File(repo));
        String currentCommit = GitUtil.currentCommit(new File(repo));

        if (!branch.equals(currentBranch)) {
          writeJson(exchange, 400,
              "{ \"error\": \"requested branch " + branch + " but current branch is " + currentBranch
                  + ". Please checkout " + branch + " first.\" }");
          return;
        }

        if (!"latest".equals(commit) && !commit.equals(currentCommit)) {
          writeJson(exchange, 400,
              "{ \"error\": \"requested commit " + commit + " but current HEAD is " + currentCommit
                  + ". Please checkout the requested commit first.\" }");
          return;
        }
      } catch (Exception e) {
        writeJson(exchange, 500, "{ \"error\": \"git check failed: " + e.getMessage() + "\" }");
        return;
      }
    }

    PipelineConfig cfg = PipelineConfig.fromFile(content);
    if (!cfg.isvalidConfig()) {
      String resp = "{ \"valid\": false, \"messages\": " + toJsonArray(cfg.getVerificationMsg()) + " }";
      writeJson(exchange, 200, resp);
      return;
    }

    int id = -1;
    try {
      id = wm.getRunWorker(content, repo, commit, branch);

      while (!wm.getWorkerStatus(id)) {
        try {
          Thread.sleep(5);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          writeJson(exchange, 500, "{ \"error\": \"interrupted while waiting for run worker\" }");
          return;
        }
      }

      String resp = "{ \"valid\": true, \"messages\": " + toJsonArray(wm.getWorkerMessages(id)) + " }";
      wm.removeWorker(id);
      writeJson(exchange, 200, resp);

    } catch (Exception e) {
      if (id != -1) wm.removeWorker(id);
      writeJson(exchange, 500, "{ \"error\": \"server error: " + e.getMessage() + "\" }");
    }
  }

  private static void writeJson(HttpExchange exchange, int code, String json) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(code, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private static String getQueryParam(String query, String key) {
    if (query == null) return null;
    for (String part : query.split("&")) {
      String[] kv = part.split("=", 2);
      if (kv.length == 2 && kv[0].equals(key))
        return URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
    }
    return null;
  }
}