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
import org.springframework.test.context.ActiveProfiles;

/**
 * Prod with fault injection re-enabled, as for an interactive hosted Cockpit sandbox: fault rules
 * are open while registry mutations stay guarded, and no token is configured.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "finsim.platform.fault-injection-enabled=true",
      "finsim.registry.internal-hosts=localhost",
      "spring.datasource.password=unused-testcontainers-provides-credentials"
    })
@ActiveProfiles("prod")
@Import(TestcontainersConfiguration.class)
class AdminGuardSandboxToggleTests {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @Value("${local.server.port}")
  int port;

  @Autowired FaultService faultService;

  @AfterEach
  void clearFaults() {
    faultService.clearAll();
  }

  @Test
  @DisplayName("Fault rules stay interactive while registry mutations are guarded")
  void togglesAreIndependent() throws Exception {
    HttpResponse<String> fault = post(port, "/api/v1/faults", faultJson(), null);
    assertThat(fault.statusCode()).as(fault.body()).isEqualTo(201);

    HttpResponse<String> network = post(port, "/api/v1/networks", networkJson(uniqueId()), null);
    assertThat(network.statusCode()).isEqualTo(403);
    assertThat(JsonPath.<String>read(network.body(), "$.code")).isEqualTo("ADMIN_DISABLED");
  }

  @Test
  @DisplayName("With no token configured, no bearer value unlocks guarded routes")
  void noTokenConfiguredMeansNoBypass() throws Exception {
    for (String auth : new String[] {"Bearer ", "Bearer null", "Bearer undefined"}) {
      assertThat(post(port, "/api/v1/networks", networkJson(uniqueId()), auth).statusCode())
          .as(auth)
          .isEqualTo(403);
    }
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

  private static String faultJson() {
    return "{\"target\":\"bank-b\",\"type\":\"DELAY\",\"delayMs\":10,\"probability\":1.0}";
  }
}
