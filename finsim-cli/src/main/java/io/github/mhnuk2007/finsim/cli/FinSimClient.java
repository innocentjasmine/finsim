package io.github.mhnuk2007.finsim.cli;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Minimal HTTP client for FinSim's administration API. */
final class FinSimClient {

  static final class InvalidPathSegmentException extends IllegalArgumentException {
    InvalidPathSegmentException() {
      super("Path segment must not be '.' or '..'.");
    }
  }

  record Response(int status, String body) {
    boolean ok() {
      return status >= 200 && status < 300;
    }
  }

  private final HttpClient http = HttpClient.newHttpClient();
  private final String baseUrl;
  private final String adminToken;

  FinSimClient(String baseUrl) {
    this(baseUrl, null);
  }

  FinSimClient(String baseUrl, String adminToken) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.adminToken = adminToken == null || adminToken.isBlank() ? null : adminToken.trim();
  }

  private HttpRequest.Builder requestBuilder(String path) {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(resolveUri(path))
            .timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json");
    if (adminToken != null) {
      builder.header("Authorization", "Bearer " + adminToken);
    }
    return builder;
  }

  String baseUrl() {
    return baseUrl;
  }

  static String encodeQueryValue(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  static String encodePathSegment(String segment) {
    if (".".equals(segment) || "..".equals(segment)) {
      throw new InvalidPathSegmentException();
    }

    StringBuilder encoded = new StringBuilder();
    for (byte value : segment.getBytes(StandardCharsets.UTF_8)) {
      int b = value & 0xff;
      if ((b >= 'A' && b <= 'Z')
          || (b >= 'a' && b <= 'z')
          || (b >= '0' && b <= '9')
          || b == '-'
          || b == '.'
          || b == '_'
          || b == '~') {
        encoded.append((char) b);
      } else {
        encoded.append('%');
        encoded.append("0123456789ABCDEF".charAt(b >>> 4));
        encoded.append("0123456789ABCDEF".charAt(b & 0x0f));
      }
    }
    return encoded.toString();
  }

  private URI resolveUri(String path) {
    URI baseUri = URI.create(baseUrl);
    if (baseUri.getRawQuery() != null || baseUri.getRawFragment() != null) {
      throw new IllegalArgumentException("FinSim base URL must not contain a query or fragment");
    }

    String normalizedBaseUrl = baseUrl;
    while (normalizedBaseUrl.endsWith("/")) {
      normalizedBaseUrl = normalizedBaseUrl.substring(0, normalizedBaseUrl.length() - 1);
    }

    String normalizedPath = path;
    while (normalizedPath.startsWith("/")) {
      normalizedPath = normalizedPath.substring(1);
    }

    return URI.create(normalizedBaseUrl + "/" + normalizedPath);
  }

  Response get(String path) throws IOException, InterruptedException {
    HttpRequest request = requestBuilder(path).GET().build();
    return send(request);
  }

  Response post(String path, String json) throws IOException, InterruptedException {
    return post(path, json, null);
  }

  Response post(String path, String json, String idempotencyKey)
      throws IOException, InterruptedException {
    HttpRequest.Builder builder = requestBuilder(path).header("Content-Type", "application/json");

    if (idempotencyKey != null && !idempotencyKey.isBlank()) {
      builder.header("Idempotency-Key", idempotencyKey);
    }

    HttpRequest request =
        builder
            .POST(json != null ? BodyPublishers.ofString(json) : BodyPublishers.noBody())
            .build();
    return send(request);
  }

  Response post(String path) throws IOException, InterruptedException {
    return post(path, null, null);
  }

  Response patch(String path, String json) throws IOException, InterruptedException {
    HttpRequest request =
        requestBuilder(path)
            .header("Content-Type", "application/json")
            .method("PATCH", BodyPublishers.ofString(json))
            .build();
    return send(request);
  }

  Response delete(String path) throws IOException, InterruptedException {
    HttpRequest request = requestBuilder(path).DELETE().build();
    return send(request);
  }

  private Response send(HttpRequest request) throws IOException, InterruptedException {
    var response = http.send(request, BodyHandlers.ofString());
    return new Response(response.statusCode(), response.body());
  }
}
