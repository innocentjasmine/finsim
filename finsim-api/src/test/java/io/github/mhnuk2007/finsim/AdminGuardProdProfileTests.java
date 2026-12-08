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
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Issue #177: under the {@code prod} profile, mutating administrative routes are guarded and only a
 * valid admin bearer token can call them. Read-only routes stay open.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "finsim.platform.admin-token=" + AdminGuardProdProfileTests.TOKEN,
      // Lets the seeded bank-a/bank-b and test institutions use localhost with SSRF checks on.
      "finsim.registry.internal-hosts=localhost",
      "spring.datasource.password=unused-testcontainers-provides-credentials"
    })
@ActiveProfiles("prod")
@Import(TestcontainersConfiguration.class)
class AdminGuardProdProfileTests {

  static final String TOKEN = "test-admin-token-0123456789abcdef0123456789abcdef";

  @Value("${local.server.port}")
  int port;

  @Autowired FaultService faultService;

  private final HttpClient http = HttpClient.newHttpClient();

  @AfterEach
  void clearFaults() {
    faultService.clearAll();
  }

  static Stream<Arguments> guardedRoutes() {
    String id = uniqueId();
    return Stream.of(
        Arguments.of("POST", "/api/v1/networks", networkJson(id)),
        Arguments.of("POST", "/api/v1/institutions", institutionJson(id)),
        Arguments.of("PATCH", "/api/v1/institutions/bank-a", "{\"status\":\"SUSPENDED\"}"),
        Arguments.of("POST", "/api/v1/networks/sandbox/members", "{\"institutionId\":\"bank-a\"}"),
        Arguments.of("DELETE", "/api/v1/networks/sandbox/members/bank-a", null),
        Arguments.of("POST", "/api/v1/faults", faultJson()),
        Arguments.of("DELETE", "/api/v1/faults", null),
        Arguments.of("DELETE", "/api/v1/faults/any-fault-id", null));
  }

  @ParameterizedTest(name = "{0} {1} without a token returns 403 ADMIN_DISABLED")
  @MethodSource("guardedRoutes")
  void guardedRoutesRejectAnonymousCalls(String method, String path, String body) throws Exception {
    HttpResponse<String> response = send(method, path, body, null);

    assertAdminDisabled(response);
  }

  @ParameterizedTest(name = "{0} {1} with a wrong token returns 403 ADMIN_DISABLED")
  @MethodSource("guardedRoutes")
  void guardedRoutesRejectWrongToken(String method, String path, String body) throws Exception {
    assertAdminDisabled(send(method, path, body, "Bearer " + TOKEN + "x"));
    assertAdminDisabled(send(method, path, body, "Bearer " + TOKEN.substring(1)));
    assertAdminDisabled(send(method, path, body, "Basic " + TOKEN));
    assertAdminDisabled(send(method, path, body, TOKEN));
    assertAdminDisabled(send(method, path, body, "Bearer "));
  }

  @Test
  @DisplayName("Rejected anonymous calls do not change registry or fault state")
  void rejectedCallsHaveNoSideEffects() throws Exception {
    String id = uniqueId();
    String auth = "Bearer " + TOKEN;
    HttpResponse<String> createdFault = send("POST", "/api/v1/faults", faultJson(), auth);
    assertThat(createdFault.statusCode()).isEqualTo(201);

    assertAdminDisabled(send("POST", "/api/v1/networks", networkJson(id), null));
    assertAdminDisabled(send("POST", "/api/v1/institutions", institutionJson(id), null));
    assertAdminDisabled(
        send("PATCH", "/api/v1/institutions/bank-a", "{\"status\":\"SUSPENDED\"}", null));
    assertAdminDisabled(send("DELETE", "/api/v1/networks/sandbox/members/bank-a", null, null));
    assertAdminDisabled(send("DELETE", "/api/v1/faults", null, null));

    assertThat(send("GET", "/api/v1/networks/" + id, null, null).statusCode()).isEqualTo(404);
    assertThat(send("GET", "/api/v1/institutions/" + id, null, null).statusCode()).isEqualTo(404);
    HttpResponse<String> bankA = send("GET", "/api/v1/institutions/bank-a", null, null);
    assertThat(bankA.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(bankA.body(), "$.status")).isEqualTo("ACTIVE");
    HttpResponse<String> sandbox = send("GET", "/api/v1/networks/sandbox", null, null);
    assertThat(JsonPath.<java.util.List<String>>read(sandbox.body(), "$.memberIds"))
        .contains("bank-a");
    HttpResponse<String> faults = send("GET", "/api/v1/faults", null, null);
    assertThat(JsonPath.<java.util.List<?>>read(faults.body(), "$")).hasSize(1);
  }

  @Test
  @DisplayName("Path variants of guarded routes never reach a handler anonymously")
  void pathVariantsCannotBypassTheGuard() throws Exception {
    for (String path :
        new String[] {
          "/api/v1/networks/", "/api/v1//networks", "/api/v1/networks;x=y", "/api/v1/./networks"
        }) {
      int status = send("POST", path, networkJson(uniqueId()), null).statusCode();
      assertThat(status < 200 || status >= 300).as("%s returned %d", path, status).isTrue();
    }
  }

  @Test
  @DisplayName("A valid admin token can call every guarded route under prod")
  void validTokenAllowsGuardedRoutes() throws Exception {
    String auth = "Bearer " + TOKEN;
    String networkId = uniqueId();
    String institutionId = uniqueId();

    HttpResponse<String> network = send("POST", "/api/v1/networks", networkJson(networkId), auth);
    assertThat(network.statusCode()).as(network.body()).isEqualTo(201);

    HttpResponse<String> institution =
        send("POST", "/api/v1/institutions", institutionJson(institutionId), auth);
    assertThat(institution.statusCode()).as(institution.body()).isEqualTo(201);

    HttpResponse<String> suspended =
        send("PATCH", "/api/v1/institutions/" + institutionId, "{\"status\":\"SUSPENDED\"}", auth);
    assertThat(suspended.statusCode()).as(suspended.body()).isEqualTo(200);
    assertThat(JsonPath.<String>read(suspended.body(), "$.status")).isEqualTo("SUSPENDED");

    HttpResponse<String> member =
        send(
            "POST",
            "/api/v1/networks/" + networkId + "/members",
            "{\"institutionId\":\"" + institutionId + "\"}",
            // The scheme name is case-insensitive (RFC 9110).
            "bearer " + TOKEN);
    assertThat(member.statusCode()).as(member.body()).isEqualTo(200);
    assertThat(JsonPath.<String>read(member.body(), "$.memberIds[0]")).isEqualTo(institutionId);

    assertThat(
            send(
                    "DELETE",
                    "/api/v1/networks/" + networkId + "/members/" + institutionId,
                    null,
                    auth)
                .statusCode())
        .isEqualTo(204);

    HttpResponse<String> fault = send("POST", "/api/v1/faults", faultJson(), auth);
    assertThat(fault.statusCode()).as(fault.body()).isEqualTo(201);
    String faultId = JsonPath.read(fault.body(), "$.faultId");

    assertThat(send("DELETE", "/api/v1/faults/" + faultId, null, auth).statusCode()).isEqualTo(204);

    assertThat(send("POST", "/api/v1/faults", faultJson(), auth).statusCode()).isEqualTo(201);
    assertThat(send("DELETE", "/api/v1/faults", null, auth).statusCode()).isEqualTo(204);
  }

  @Test
  @DisplayName("Read-only routes stay open without a token under prod")
  void readRoutesStayOpen() throws Exception {
    for (String path :
        new String[] {
          "/api/v1/networks",
          "/api/v1/networks/sandbox",
          "/api/v1/networks/sandbox/directory",
          "/api/v1/institutions",
          "/api/v1/institutions/bank-a",
          "/api/v1/faults"
        }) {
      assertThat(send("GET", path, null, null).statusCode()).as(path).isEqualTo(200);
    }
  }

  private static void assertAdminDisabled(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .contains("application/json");
    assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("ADMIN_DISABLED");
    assertThat(JsonPath.<String>read(response.body(), "$.message")).doesNotContain(TOKEN);
  }

  private HttpResponse<String> send(String method, String path, String body, String authorization)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    if (authorization != null) {
      request.header("Authorization", authorization);
    }
    return http.send(request.build(), BodyHandlers.ofString());
  }

  private static String uniqueId() {
    return "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
  }

  private static String networkJson(String id) {
    return "{\"id\":\"%s\",\"name\":\"Guarded\",\"currencies\":[\"USD\"]}".formatted(id);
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
