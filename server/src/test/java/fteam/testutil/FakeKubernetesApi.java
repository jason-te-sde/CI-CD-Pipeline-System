package fteam.testutil;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.kubernetes.client.openapi.ApiClient;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A minimal in-process stand-in for the Kubernetes API server, covering the calls that {@code
 * KubernetesJobExecutor} makes. Like the real API server it keeps names unique per kind, answers a
 * duplicate name with 409, and fills in {@code generateName}. Every request is recorded.
 */
public final class FakeKubernetesApi implements AutoCloseable {

  private static final String JOBS = "/apis/batch/v1/namespaces/default/jobs";
  private static final String PVCS = "/api/v1/namespaces/default/persistentvolumeclaims";
  private static final String PODS = "/api/v1/namespaces/default/pods";
  private static final String DNS_LABEL = "[a-z0-9]([-a-z0-9]*[a-z0-9])?";
  private static final String LABEL_VALUE = "([A-Za-z0-9]([-A-Za-z0-9_.]*[A-Za-z0-9])?)?";
  private static final int MAX_NAME = 63;
  private static final int MAX_GENERATE_BASE = 58;
  private static final String SUCCESS =
      "{\"kind\":\"Status\",\"apiVersion\":\"v1\",\"status\":\"Success\"}";

  /** One request as the fake API server received it. */
  public record Request(String method, String path, String body) {

    /**
     * Parses the request body as a JSON object.
     *
     * @return the parsed body
     */
    public JsonObject json() {
      return JsonParser.parseString(body).getAsJsonObject();
    }
  }

  private final HttpServer server;
  private final List<Request> received = new CopyOnWriteArrayList<>();
  private final Map<String, Boolean> jobs = new ConcurrentHashMap<>();
  private final Map<String, Boolean> pvcs = new ConcurrentHashMap<>();
  private final Random random = new Random(7);
  private volatile String podNode = "node-a";
  private volatile int jobCreateStatus;
  private volatile boolean jobsFail;

  private FakeKubernetesApi(HttpServer server) {
    this.server = server;
  }

  /**
   * Starts a fake API server on a free local port.
   *
   * @return the running fake
   * @throws IOException when the port cannot be bound
   */
  public static FakeKubernetesApi start() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    FakeKubernetesApi api = new FakeKubernetesApi(server);
    server.createContext("/", api::handle);
    server.start();
    return api;
  }

  /**
   * Returns a Kubernetes API client pointed at this fake.
   *
   * @return API client
   */
  public ApiClient client() {
    ApiClient client = new ApiClient();
    client.setBasePath("http://127.0.0.1:" + server.getAddress().getPort());
    return client;
  }

  /**
   * Makes every later Job create fail with the given HTTP status.
   *
   * @param status HTTP status code to return
   */
  public void failJobCreates(int status) {
    this.jobCreateStatus = status;
  }

  /** Makes every later Job report one failed pod instead of one succeeded pod. */
  public void failJobs() {
    this.jobsFail = true;
  }

  /**
   * Sets the node that pods of later Jobs report in {@code spec.nodeName}; {@code null} makes
   * the pod list empty.
   *
   * @param node node name
   */
  public void podsRunOn(String node) {
    this.podNode = node;
  }

  /**
   * Returns the recorded requests with the given method whose path starts with the prefix.
   *
   * @param method HTTP method
   * @param pathPrefix path prefix
   * @return matching requests in arrival order
   */
  public List<Request> requests(String method, String pathPrefix) {
    return received.stream()
        .filter(r -> r.method().equals(method) && r.path().startsWith(pathPrefix))
        .toList();
  }

  /**
   * Returns the recorded Job create requests.
   *
   * @return Job create requests in arrival order
   */
  public List<Request> jobCreates() {
    return requests("POST", JOBS);
  }

  /**
   * Returns the recorded Job delete requests.
   *
   * @return Job delete requests in arrival order
   */
  public List<Request> jobDeletes() {
    return requests("DELETE", JOBS);
  }

  /**
   * Reports whether a PVC with the given name currently exists.
   *
   * @param name PVC name
   * @return {@code true} when it exists
   */
  public boolean pvcExists(String name) {
    return pvcs.containsKey(name);
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handle(HttpExchange exchange) throws IOException {
    String method = exchange.getRequestMethod();
    String path = exchange.getRequestURI().getPath();
    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    received.add(new Request(method, path, body));

    if ("POST".equals(method) && path.equals(JOBS)) {
      if (jobCreateStatus != 0) {
        reply(exchange, jobCreateStatus, status(jobCreateStatus, "Rejected"));
        return;
      }
      create(exchange, body, jobs, "batch/v1", "Job");
    } else if ("GET".equals(method) && path.startsWith(JOBS + "/")) {
      String name = path.substring(JOBS.length() + 1);
      if (jobs.containsKey(name)) {
        String status = jobsFail ? "{\"failed\":1}" : "{\"succeeded\":1}";
        reply(exchange, 200, object("batch/v1", "Job", name, ",\"status\":" + status));
      } else {
        reply(exchange, 404, status(404, "NotFound"));
      }
    } else if ("DELETE".equals(method) && path.startsWith(JOBS + "/")) {
      String name = path.substring(JOBS.length() + 1);
      reply(exchange, jobs.remove(name) != null ? 200 : 404, SUCCESS);
    } else if ("POST".equals(method) && path.equals(PVCS)) {
      create(exchange, body, pvcs, "v1", "PersistentVolumeClaim");
    } else if ("DELETE".equals(method) && path.startsWith(PVCS + "/")) {
      String name = path.substring(PVCS.length() + 1);
      boolean existed = pvcs.remove(name) != null;
      reply(
          exchange,
          existed ? 200 : 404,
          existed ? object("v1", "PersistentVolumeClaim", name, "") : status(404, "NotFound"));
    } else if ("GET".equals(method) && path.equals(PODS)) {
      String query = exchange.getRequestURI().getQuery();
      String job = query.substring(query.indexOf("job-name=") + "job-name=".length());
      if (podNode == null) {
        reply(exchange, 200, "{\"items\":[]}");
        return;
      }
      reply(
          exchange,
          200,
          "{\"items\":[{\"metadata\":{\"name\":\""
              + job
              + "-pod\"},\"spec\":{\"nodeName\":\""
              + podNode
              + "\"}}]}");
    } else if ("GET".equals(method) && path.startsWith(PODS + "/") && path.endsWith("/log")) {
      reply(exchange, 200, "job output\n");
    } else {
      reply(exchange, 404, status(404, "NotFound"));
    }
  }

  private void create(
      HttpExchange exchange, String body, Map<String, Boolean> store, String api, String kind)
      throws IOException {
    JsonObject meta = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("metadata");
    String name;
    if (meta.has("name")) {
      name = meta.get("name").getAsString();
    } else {
      // Like the API server: keep at most 58 characters of the base, then add 5 random ones.
      String base = meta.get("generateName").getAsString();
      name = base.substring(0, Math.min(base.length(), MAX_GENERATE_BASE)) + suffix();
    }
    boolean badLabel =
        meta.has("labels")
            && meta.getAsJsonObject("labels").entrySet().stream()
                .map(e -> e.getValue().getAsString())
                .anyMatch(v -> !v.matches(LABEL_VALUE) || v.length() > MAX_NAME);
    if (!name.matches(DNS_LABEL) || name.length() > MAX_NAME || badLabel) {
      reply(exchange, 422, status(422, "Invalid"));
      return;
    }
    if (store.putIfAbsent(name, Boolean.TRUE) != null) {
      reply(exchange, 409, status(409, "AlreadyExists"));
      return;
    }
    reply(exchange, 201, object(api, kind, name, ""));
  }

  private String suffix() {
    String alphabet = "bcdfghjklmnpqrstvwxz2456789";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 5; i++) {
      sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
    }
    return sb.toString();
  }

  private static String object(String api, String kind, String name, String extra) {
    return "{\"apiVersion\":\""
        + api
        + "\",\"kind\":\""
        + kind
        + "\",\"metadata\":{\"name\":\""
        + name
        + "\",\"namespace\":\"default\"}"
        + extra
        + "}";
  }

  private static String status(int code, String reason) {
    return "{\"kind\":\"Status\",\"apiVersion\":\"v1\",\"status\":\"Failure\",\"reason\":\""
        + reason
        + "\",\"code\":"
        + code
        + "}";
  }

  private static void reply(HttpExchange exchange, int code, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    String type = body.startsWith("{") ? "application/json" : "text/plain";
    exchange.getResponseHeaders().add("Content-Type", type);
    exchange.sendResponseHeaders(code, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }
}
