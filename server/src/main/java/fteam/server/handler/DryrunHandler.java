package fteam.server.handler;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import fteam.engine.Job;
import fteam.engine.PipelineConfig;

public class DryrunHandler implements HttpHandler {

  @Override
  public void handle(HttpExchange exchange) throws IOException {
    String method = exchange.getRequestMethod();

    if ("POST".equalsIgnoreCase(method)) {
      handlePost(exchange);
    } else if ("GET".equalsIgnoreCase(method)) {
      handleGet(exchange);
    } else {
      sendJson(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
    }
  }

  private void handlePost(HttpExchange exchange) throws IOException {
    String yamlContent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

    if (yamlContent.isBlank()) {
      sendJson(exchange, 400, "{\"error\":\"request body is empty\"}");
      return;
    }

    sendJson(exchange, 200, buildDryrunResponse(PipelineConfig.fromYamlString(yamlContent)));
  }

  private void handleGet(HttpExchange exchange) throws IOException {
    Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
    String content = params.get("file");

    if (content == null || content.isBlank()) {
      sendJson(exchange, 400, "{\"error\":\"Missing required query parameter: file\"}");
      return;
    }

    sendJson(exchange, 200, buildDryrunResponse(PipelineConfig.fromFile(content)));
  }

  private String buildDryrunResponse(PipelineConfig cfg) {
    StringBuilder resp = new StringBuilder();

    if (!cfg.isvalidConfig()) {
      resp.append("{\"valid\":false,\"messages\":")
          .append(toJsonArray(cfg.getVerificationMsg()))
          .append("}");
    } else {
      resp.append("{\"valid\":true,\"plan\":[");

      List<Job> plan = cfg.getExcutionSequence();
      for (int i = 0; i < plan.size(); i++) {
        Job j = plan.get(i);
        resp.append("{\"stage\":\"")
            .append(escape(j.getStage()))
            .append("\",\"job\":\"")
            .append(escape(j.getName()))
            .append("\"}");

        if (i < plan.size() - 1) {
          resp.append(",");
        }
      }

      resp.append("]}");
    }

    return resp.toString();
  }

  private void sendJson(HttpExchange exchange, int statusCode, String body) throws IOException {
    byte[] out = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(statusCode, out.length);
    exchange.getResponseBody().write(out);
    exchange.close();
  }

  private Map<String, String> parseQuery(String query) {
    Map<String, String> params = new HashMap<>();
    if (query == null || query.isBlank()) {
      return params;
    }

    for (String pair : query.split("&")) {
      String[] kv = pair.split("=", 2);
      String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
      String value = kv.length > 1
          ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8)
          : "";
      params.put(key, value);
    }
    return params;
  }

  private String toJsonArray(List<String> messages) {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < messages.size(); i++) {
      if (i > 0) sb.append(",");
      sb.append("\"").append(escape(messages.get(i))).append("\"");
    }
    sb.append("]");
    return sb.toString();
  }

  private String escape(String s) {
    return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}