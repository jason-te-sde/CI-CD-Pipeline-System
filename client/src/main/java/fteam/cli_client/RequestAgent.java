package fteam.cli_client;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class RequestAgent {

  public static final List<String> MESSAGES = new ArrayList<>();

  private static final String BASE_URL =
      System.getenv().getOrDefault("CICD_SERVER_URL", "http://localhost:8080");
  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  public static void requestVerifyWorker(String filePath) {
    String url = BASE_URL + "/api/pipelines/verify?file=" + enc(filePath);
    request(url);
  }

  public static void postVerifyWorker(String yamlContent) {
    String url = BASE_URL + "/api/pipelines/verify";
    post(url, yamlContent);
  }

  public static void requestDryrunWorker(String filePath) {
    String url = BASE_URL + "/api/pipelines/dryrun?file=" + enc(filePath);
    request(url);
  }

  public static void postDryrunWorker(String yamlContent) {
    String url = BASE_URL + "/api/pipelines/dryrun";
    post(url, yamlContent);
  }

  public static void requestRunWorker(String filePath, String repo, String branch, String commit) {
    String url = BASE_URL
        + "/api/pipelines/run?file=" + enc(filePath)
        + "&repo=" + enc(repo)
        + "&branch=" + enc(branch)
        + "&commit=" + enc(commit);
    request(url);
  }

  public static void postRunWorker(String yamlContent, String repo, String branch, String commit) {
    String url = BASE_URL
        + "/api/pipelines/run?repo=" + enc(repo)
        + "&branch=" + enc(branch)
        + "&commit=" + enc(commit);
    post(url, yamlContent);
  }

  public static void requestReportWorker(
      String pipelineName, String runNo, String stageName, String jobName) {

    StringBuilder url = new StringBuilder(BASE_URL + "/api/pipelines/report?pipeline=" + enc(pipelineName));

    if (runNo != null && !runNo.isBlank()) {
      url.append("&run=").append(enc(runNo));
    }
    if (stageName != null && !stageName.isBlank()) {
      url.append("&stage=").append(enc(stageName));
    }
    if (jobName != null && !jobName.isBlank()) {
      url.append("&job=").append(enc(jobName));
    }

    request(url.toString());
  }

  public static void getReportByPath(
      String pipelineName, String runNo, String stageName, String jobName) {

    StringBuilder url = new StringBuilder(
        BASE_URL + "/api/pipelines/" + enc(pipelineName) + "/runs");

    if (runNo != null && !runNo.isBlank()) {
      url.append("/").append(enc(runNo));
    }
    if (stageName != null && !stageName.isBlank()) {
      url.append("/").append(enc(stageName));
    }
    if (jobName != null && !jobName.isBlank()) {
      url.append("/").append(enc(jobName));
    }

    request(url.toString());
  }

  private static void request(String url) {
    MESSAGES.clear();

    HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(url))
        .GET()
        .build();

    try {
      HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

      MESSAGES.add(response.body());

    } catch (IOException | InterruptedException e) {
      MESSAGES.add("ERROR: " + e.getMessage());
      Thread.currentThread().interrupt();
    }
  }

  private static void post(String url, String body) {
    MESSAGES.clear();

    HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(url))
        .header("Content-Type", "text/plain; charset=utf-8")
        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
        .build();

    try {
      HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());

      MESSAGES.add(response.body());

    } catch (IOException | InterruptedException e) {
      MESSAGES.add("ERROR: " + e.getMessage());
      Thread.currentThread().interrupt();
    }
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }
}