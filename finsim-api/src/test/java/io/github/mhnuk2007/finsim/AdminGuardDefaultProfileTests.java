package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.faults.FaultService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Default (local development) profile: guarded routes stay open with no token configured. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AdminGuardDefaultProfileTests {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @Value("${local.server.port}")
  int port;

  @Autowired FaultService faultService;

  @AfterEach
  void clearFaults() {
    faultService.clearAll();
  }

  @Test
  @DisplayName("Guarded routes succeed without a token in local development")
  void guardedRoutesAreOpen() throws Exception {
    String networkId = uniqueId();
    String institutionId = uniqueId();
    assertThat(post(port, "/api/v1/networks", networkJson(networkId), null).statusCode())
        .isEqualTo(201);
    assertThat(
            post(port, "/api/v1/institutions", institutionJson(institutionId), null).statusCode())
        .isEqualTo(201);
    assertThat(
            send(
                    port,
                    "PATCH",
                    "/api/v1/institutions/" + institutionId,
                    "{\"status\":\"SUSPENDED\"}",
                    null)
                .statusCode())
        .isEqualTo(200);
    assertThat(
            post(
                    port,
                    "/api/v1/networks/" + networkId + "/members",
                    "{\"institutionId\":\"" + institutionId + "\"}",
                    null)
                .statusCode())
        .isEqualTo(200);
    assertThat(
            send(
                    port,
                    "DELETE",
                    "/api/v1/networks/" + networkId + "/members/" + institutionId,
                    null,
                    null)
                .statusCode())
        .isEqualTo(204);

    HttpResponse<String> fault = post(port, "/api/v1/faults", faultJson(), null);
    assertThat(fault.statusCode()).isEqualTo(201);
    String faultId = JsonPath.read(fault.body(), "$.faultId");
    assertThat(send(port, "DELETE", "/api/v1/faults/" + faultId, null, null).statusCode())
        .isEqualTo(204);

    assertThat(post(port, "/api/v1/faults", faultJson(), null).statusCode()).isEqualTo(201);
    assertThat(send(port, "DELETE", "/api/v1/faults", null, null).statusCode()).isEqualTo(204);
  }

  @Test
  @DisplayName("An Authorization header is ignored when the guard is open")
  void unexpectedAuthorizationHeaderIsIgnored() throws Exception {
    assertThat(
            post(port, "/api/v1/networks", networkJson(uniqueId()), "Bearer not-a-real-token")
                .statusCode())
        .isEqualTo(201);
  }

  private static HttpResponse<String> post(int port, String path, String body, String auth)
      throws Exception {
    return send(port, "POST", path, body, auth);
  }

  private static HttpResponse<String> send(
      int port, String method, String path, String body, String auth) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    if (auth != null) {
      request.header("Authorization", auth);
    }
    return HTTP.send(request.build(), BodyHandlers.ofString());
  }

  private static String uniqueId() {
    return "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
  }

  private static String networkJson(String id) {
    return "{\"id\":\"%s\",\"name\":\"Toggle\",\"currencies\":[\"USD\"]}".formatted(id);
  }

  private static String institutionJson(String id) {
    return """
        {"id":"%s","name":"Test bank","type":"BANK","baseUrl":"http://localhost:9500",\
        "capabilities":["ACCOUNT_DEBIT","ACCOUNT_CREDIT","STATUS_QUERY"]}"""
        .formatted(id);
  }

  private static String faultJson() {
    return "{\"target\":\"bank-b\",\"type\":\"DELAY\",\"delayMs\":10,\"probability\":1.0}";
  }
}
