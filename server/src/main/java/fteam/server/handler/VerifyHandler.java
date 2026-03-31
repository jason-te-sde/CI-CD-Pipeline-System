package fteam.server.handler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import fteam.engine.PipelineConfig;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class VerifyHandler implements HttpHandler {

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
    String yamlContent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

    if (yamlContent.isBlank()) {
      writeJson(exchange, 400, "{ \"error\": \"request body is empty\" }");
      return;
    }

    PipelineConfig cfg = PipelineConfig.fromYamlString(yamlContent);

    String resp = "{ \"valid\": " + cfg.isvalidConfig()
        + ", \"messages\": " + toJsonArray(cfg.getVerificationMsg()) + " }";

    writeJson(exchange, 200, resp);
  }

  private void handleGet(HttpExchange exchange) throws IOException {
    Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
    String file = params.get("file");

    if (file == null || file.isBlank()) {
      writeJson(exchange, 400, "{ \"error\": \"missing query param: file\" }");
      return;
    }

    PipelineConfig cfg = PipelineConfig.fromFile(file);

    String resp = "{ \"valid\": " + cfg.isvalidConfig()
        + ", \"messages\": " + toJsonArray(cfg.getVerificationMsg()) + " }";

    writeJson(exchange, 200, resp);
  }

  private static void writeJson(HttpExchange exchange, int code, String json) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(code, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  private static Map<String, String> parseQuery(String raw) {
    Map<String, String> map = new HashMap<>();
    if (raw == null || raw.isBlank()) return map;

    for (String part : raw.split("&")) {
      String[] kv = part.split("=", 2);
      String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
      String value = kv.length > 1
          ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8)
          : "";
      map.put(key, value);
    }
    return map;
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
    return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
  }
}