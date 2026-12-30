package io.github.mhnuk2007.finsim.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.sun.net.httpserver.HttpServer;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.CallStatus;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.MoneyPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

class ParticipantClientTest {

  private RestClient.Builder restClientBuilder;
  private MockRestServiceServer mockServer;
  private ParticipantClient client;

  @BeforeEach
  void setUp() {
    restClientBuilder = RestClient.builder();
    mockServer = MockRestServiceServer.bindTo(restClientBuilder).build();
    client = new ParticipantClient(restClientBuilder.build());
  }

  private static LegRequestPayload leg(String transactionId) {
    return new LegRequestPayload(
        transactionId,
        "CREDIT",
        "ACC-1",
        new MoneyPayload("10.00", "USD"),
        "REF-" + transactionId,
        null,
        "SYNTHETIC");
  }

  private static String debitResult(String id, String status, String reference) {
    return """
    {"transactionId":"%s","direction":"DEBIT","provenance":"SYNTHETIC",
     "status":"%s","participantReference":"%s"}
    """
        .formatted(id, status, reference);
  }

  @Test
  @DisplayName(
      "Issue #52: HTTP 422 with JSON error body is classified as REJECTED with reason code")
  void http422ClassifiedAsRejectedWithReasonCode() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Idempotency-Key", "idemp-key-1"))
        .andRespond(
            withStatus(HttpStatus.UNPROCESSABLE_ENTITY)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\": \"AM04\", \"message\": \"Insufficient funds.\"}"));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-1",
            "DEBIT",
            "ACC-1",
            new MoneyPayload("100.00", "USD"),
            "REF-1",
            null,
            "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-1", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("AM04");
    assertThat(outcome.errorMessage()).isEqualTo("Insufficient funds.");
    mockServer.verify();
  }

  @Test
  @DisplayName("Issue #52: HTTP 400 is classified as REJECTED with reason code")
  void http400ClassifiedAsRejected() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withStatus(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\": \"AC01\", \"message\": \"Account does not exist.\"}"));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-2", "DEBIT", "ACC-X", new MoneyPayload("50.00", "USD"), "REF-2", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-2", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("AC01");
    mockServer.verify();
  }

  @Test
  @DisplayName("HTTP 200/201 with COMPLETED is classified as COMPLETED")
  void http200ClassifiedAsCompleted() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(jsonPath("$.reversalOf").doesNotHaveJsonPath())
        .andRespond(
            withSuccess(
                debitResult("tx-3", "COMPLETED", "PART-REF-99"), MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-3", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-3", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-3", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.COMPLETED);
    assertThat(outcome.participantReference()).isEqualTo("PART-REF-99");
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #116: HTTP 200 with status ACCEPTED is classified as TIMED_OUT (holds in UNKNOWN)")
  void http200WithAcceptedClassifiedAsTimedOut() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                debitResult("tx-4", "ACCEPTED", "ASYNC-REF-1"), MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-4", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-4", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-4", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).contains("asynchronous status: ACCEPTED");
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #116: HTTP 200 with status PENDING is classified as TIMED_OUT (holds in UNKNOWN)")
  void http200WithPendingClassifiedAsTimedOut() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                debitResult("tx-5", "PENDING", "PENDING-REF-1"), MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-5", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-5", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-5", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).contains("asynchronous status: PENDING");
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #116: HTTP 200 with application status REJECTED is classified as REJECTED with reasonCode")
  void http200WithRejectedClassifiedAsRejected() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                """
                {"transactionId":"tx-6","direction":"DEBIT","provenance":"SYNTHETIC",
                 "status":"REJECTED","reasonCode":"AM04","participantReference":"REJ-1"}
                """,
                MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-6", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-6", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-6", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("AM04");
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #116: HTTP 200 with missing, empty, or unknown status is classified as TIMED_OUT")
  void http200WithUnknownOrMissingStatusClassifiedAsTimedOut() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                debitResult("tx-7", "SOME_FUTURE_STATUS", "REF-UNKNOWN"),
                MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-7", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-7", null, "SYNTHETIC");

    PaymentCallOutcome outcome = client.applyLeg("http://localhost:9001", "idemp-key-7", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage())
        .contains("Unrecognized participant leg status: SOME_FUTURE_STATUS");
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #128: Cloud metadata address (169.254.169.254) is rejected without network call")
  void metadataAddressIsBlocked() {
    LegRequestPayload request =
        new LegRequestPayload(
            "tx-8", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-8", null, "SYNTHETIC");

    PaymentCallOutcome outcome =
        client.applyLeg("http://169.254.169.254:80", "idemp-key-8", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("ROUTING_ERROR");
    assertThat(outcome.errorMessage()).contains("link-local or metadata address is not allowed");
    // Verify no HTTP call was dispatched to mockServer
    mockServer.verify();

    assertThatThrownBy(() -> client.queryLegStatus("http://169.254.169.254:80", "tx-8", "DEBIT"))
        .isInstanceOf(SecurityException.class)
        .hasMessageContaining("link-local or metadata address is not allowed");
  }

  @Test
  @DisplayName(
      "Issue #128 / #146: In production (allowPrivateAddresses=false), private/loopback addresses are rejected in both applyLeg and queryLegStatus")
  void privateAddressesBlockedInProduction() {
    ParticipantClient prodClient = new ParticipantClient(restClientBuilder.build(), false);

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-9", "DEBIT", "ACC-1", new MoneyPayload("10.00", "USD"), "REF-9", null, "SYNTHETIC");

    PaymentCallOutcome outcome =
        prodClient.applyLeg("http://127.0.0.1:9001", "idemp-key-9", request);

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("ROUTING_ERROR");
    assertThat(outcome.errorMessage())
        .contains("private or loopback address is not allowed in production");
    mockServer.verify();

    assertThatThrownBy(() -> prodClient.queryLegStatus("http://127.0.0.1:9001", "tx-9", "DEBIT"))
        .isInstanceOf(SecurityException.class)
        .hasMessageContaining("private or loopback address is not allowed in production");
  }

  @Test
  @DisplayName(
      "Issue #137: In production (allowPrivateAddresses=false), IPv6 ULA (fc00::/7) and CGNAT (100.64.0.0/10) are rejected")
  void ipv6UlaAndCgnatBlockedInProduction() {
    ParticipantClient prodClient = new ParticipantClient(restClientBuilder.build(), false);
    LegRequestPayload request =
        new LegRequestPayload(
            "tx-10",
            "DEBIT",
            "ACC-1",
            new MoneyPayload("10.00", "USD"),
            "REF-10",
            null,
            "SYNTHETIC");

    for (String blockedUrl :
        List.of(
            "http://[fd00::1]:9001",
            "http://[fc00::1]:9001",
            "http://100.64.0.1:9001",
            "http://100.127.255.254:9001")) {
      PaymentCallOutcome outcome = prodClient.applyLeg(blockedUrl, "idemp-key-10", request);
      assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
      assertThat(outcome.reasonCode()).isEqualTo("ROUTING_ERROR");
      assertThatThrownBy(() -> prodClient.queryLegStatus(blockedUrl, "tx-10", "DEBIT"))
          .isInstanceOf(SecurityException.class);
    }
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #136: Whitelisted internalHosts are permitted in strict mode while link-local metadata and non-whitelisted internal hosts remain blocked")
  void internalHostsWhitelistAllowsDockerServicesWithoutWeakeningMetadataOrPrivateSsrf() {
    ParticipantClient prodWithWhitelist =
        new ParticipantClient(restClientBuilder.build(), false, List.of("bank-a", "bank-b")) {
          @Override
          InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
            return switch (host) {
              case "bank-a" ->
                  new InetAddress[] {InetAddress.getByAddress(new byte[] {(byte) 172, 18, 0, 3})};
              case "bank-b" ->
                  new InetAddress[] {
                    InetAddress.getByAddress(
                        new byte[] {(byte) 169, (byte) 254, (byte) 169, (byte) 254})
                  };
              case "evil-internal" ->
                  new InetAddress[] {InetAddress.getByAddress(new byte[] {(byte) 172, 18, 0, 9})};
              default -> super.resolveHostAddresses(host);
            };
          }
        };

    mockServer
        .expect(requestTo("http://bank-a:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                debitResult("tx-11", "COMPLETED", "DOCKER-OK"), MediaType.APPLICATION_JSON));

    LegRequestPayload request =
        new LegRequestPayload(
            "tx-11",
            "DEBIT",
            "ACC-1",
            new MoneyPayload("10.00", "USD"),
            "REF-11",
            null,
            "SYNTHETIC");

    PaymentCallOutcome allowed =
        prodWithWhitelist.applyLeg("http://bank-a:9001", "idemp-key-11", request);
    assertThat(allowed.status()).isEqualTo(CallStatus.COMPLETED);
    mockServer.verify();

    // Even a whitelisted hostname cannot resolve to link-local / metadata IP
    PaymentCallOutcome metadataRebind =
        prodWithWhitelist.applyLeg("http://bank-b:9002", "idemp-key-12", request);
    assertThat(metadataRebind.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(metadataRebind.reasonCode()).isEqualTo("ROUTING_ERROR");
    assertThat(metadataRebind.errorMessage()).contains("link-local or metadata address");

    // Non-whitelisted host resolving to RFC 1918 is still blocked
    PaymentCallOutcome nonWhitelisted =
        prodWithWhitelist.applyLeg("http://evil-internal:9003", "idemp-key-13", request);
    assertThat(nonWhitelisted.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(nonWhitelisted.reasonCode()).isEqualTo("ROUTING_ERROR");
    assertThat(nonWhitelisted.errorMessage())
        .contains("private or loopback address is not allowed in production");
  }

  // ---------------------------------------------------------------------------------------------
  // Issue #188: redirect SSRF bypass and DNS fail-open
  // ---------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308})
  @DisplayName(
      "Issue #188: GET redirect is never followed over a real socket and is not read as 'no record'")
  void getRedirectIsNotFollowedOverRealSocket(int redirectStatus) throws Exception {
    RedirectFixture fixture = RedirectFixture.start(redirectStatus);
    try {
      ParticipantClient real =
          new ParticipantClient(Duration.ofSeconds(2), Duration.ofSeconds(2), true);

      assertThatThrownBy(() -> real.queryLegStatus(fixture.redirectorBase(), "tx-r1", "CREDIT"))
          .isInstanceOfSatisfying(
              RestClientResponseException.class,
              ex -> assertThat(ex.getStatusCode().value()).isEqualTo(redirectStatus));

      assertThat(fixture.redirectorHits().get()).isEqualTo(1);
      assertThat(fixture.targetHits().get()).isZero();
    } finally {
      fixture.stop();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {307, 308})
  @DisplayName(
      "Issue #188: POST redirect is never re-sent over a real socket and is classified TIMED_OUT")
  void postRedirectIsNotFollowedOverRealSocket(int redirectStatus) throws Exception {
    RedirectFixture fixture = RedirectFixture.start(redirectStatus);
    try {
      ParticipantClient real =
          new ParticipantClient(Duration.ofSeconds(2), Duration.ofSeconds(2), true);

      PaymentCallOutcome outcome =
          real.applyLeg(fixture.redirectorBase(), "idemp-key-r2", leg("tx-r2"));

      assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
      assertThat(outcome.errorMessage()).contains("HTTP " + redirectStatus);
      assertThat(fixture.redirectorHits().get()).isEqualTo(1);
      assertThat(fixture.targetHits().get()).isZero();
    } finally {
      fixture.stop();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308})
  @DisplayName("Issue #188: POST 3xx (mock transport) is classified TIMED_OUT, not an outcome")
  void postRedirectClassifiedAsTimedOut(int redirectStatus) {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withStatus(HttpStatusCode.valueOf(redirectStatus))
                .location(URI.create("http://169.254.169.254/latest/meta-data/")));

    PaymentCallOutcome outcome =
        client.applyLeg("http://localhost:9001", "idemp-key-r3", leg("tx-r3"));

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).contains("HTTP " + redirectStatus);
    // The attacker-chosen Location must not leak into the outcome message.
    assertThat(outcome.errorMessage()).doesNotContain("169.254.169.254");
    mockServer.verify();
  }

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 303, 307, 308})
  @DisplayName("Issue #188: GET 3xx (mock transport) throws instead of returning Optional.empty()")
  void getRedirectThrowsInsteadOfEmpty(int redirectStatus) {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments/tx-r4?leg=CREDIT"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(
            withStatus(HttpStatusCode.valueOf(redirectStatus))
                .location(URI.create("http://127.0.0.1:8080/internal")));

    assertThatThrownBy(() -> client.queryLegStatus("http://localhost:9001", "tx-r4", "CREDIT"))
        .isInstanceOfSatisfying(
            RestClientResponseException.class,
            ex -> {
              assertThat(ex.getStatusCode().value()).isEqualTo(redirectStatus);
              assertThat(ex.getMessage()).doesNotContain("127.0.0.1");
            });
    mockServer.verify();
  }

  @ParameterizedTest
  @CsvSource({
    "other, CREDIT, SYNTHETIC, COMPLETED, transactionId",
    "tx, DEBIT, SYNTHETIC, COMPLETED, direction",
    "tx, CREDIT, REAL, COMPLETED, provenance",
    "tx, CREDIT, SYNTHETIC, REJECTED, reasonCode",
    "other, CREDIT, SYNTHETIC, REJECTED, transactionId",
    "tx, DEBIT, SYNTHETIC, ACCEPTED, direction"
  })
  void invalidLegCannotConfirmPostOrQuery(
      String id, String direction, String provenance, String status, String reason) {
    String body =
        """
        {"transactionId":"%s","direction":"%s","provenance":"%s","status":"%s"}
        """
            .formatted(id, direction, provenance, status);
    assertIndeterminateReply(200, body, reason);
  }

  @ParameterizedTest
  @CsvSource({
    "200, ''",
    "204, ''",
    "200, '{'",
    "200, '{}'",
    "200, '{\"direction\":\"CREDIT\",\"status\":\"COMPLETED\",\"provenance\":\"SYNTHETIC\"}'",
    "200, '{\"transactionId\":\"tx\",\"status\":\"COMPLETED\",\"provenance\":\"SYNTHETIC\"}'",
    "200, '{\"transactionId\":\"tx\",\"direction\":\"CREDIT\",\"status\":\"COMPLETED\"}'",
    "404, ''",
    "404, 'not JSON'",
    "404, '{\"code\":\"LEG_NOT_FOUND\",\"message\":42}'",
    "404, '{\"code\":\"NOT_FOUND\",\"message\":\"Wrong route\"}'",
    "404, '{\"code\":\"LEG_NOT_FOUND\"}'",
    "404, '{\"code\":\"LEG_NOT_FOUND\",\"message\":\" \"}'",
    "503, '{\"code\":\"LEG_NOT_FOUND\",\"message\":\"unavailable\"}'",
    "422, 'malformed rejection'"
  })
  void ambiguousHttpRepliesNeverEstablishAnOutcome(int status, String body) {
    assertIndeterminateReply(status, body, null);
  }

  private void assertIndeterminateReply(int status, String body, String reason) {
    String base = "http://localhost:9001";
    String url = base + "/finsim/v1/payments";
    mockServer
        .expect(requestTo(url))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body));
    mockServer
        .expect(requestTo(url + "/tx?leg=CREDIT"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(
            withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body));

    PaymentCallOutcome outcome = client.applyLeg(base, "key-305-test", leg("tx"));
    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).isNotBlank();
    var queryFailure =
        assertThatThrownBy(() -> client.queryLegStatus(base, "tx", "CREDIT"))
            .isInstanceOf(RestClientException.class);
    if (reason != null) {
      assertThat(outcome.errorMessage()).contains(reason);
      queryFailure
          .isInstanceOf(ParticipantClient.IndeterminateLegException.class)
          .hasMessageContaining(reason);
    }
    mockServer.verify();
  }

  @Test
  @DisplayName("Only a contractual 404 LEG_NOT_FOUND establishes absence")
  void missingLegReturnsEmpty() {
    mockServer
        .expect(requestTo("http://localhost:9001/finsim/v1/payments/tx-r5?leg=CREDIT"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(
            withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                    """
                    {"code":"LEG_NOT_FOUND","message":"No such leg"}
                    """));

    assertThat(client.queryLegStatus("http://localhost:9001", "tx-r5", "CREDIT")).isEmpty();
    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #188: DNS resolution failure fails closed (TIMED_OUT) without dispatching a request")
  void unresolvableHostFailsClosedWithoutDispatch() {
    ParticipantClient unresolvable =
        new ParticipantClient(restClientBuilder.build(), false) {
          @Override
          InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
            throw new UnknownHostException(host);
          }
        };

    PaymentCallOutcome outcome =
        unresolvable.applyLeg("http://flaky.example:9001", "idemp-key-r6", leg("tx-r6"));

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).contains("Participant host could not be resolved");

    assertThatThrownBy(
            () -> unresolvable.queryLegStatus("http://flaky.example:9001", "tx-r6", "CREDIT"))
        .isInstanceOf(ResourceAccessException.class)
        .hasMessageContaining("Participant host could not be resolved");

    // No expectations were registered, so any dispatched request would fail verification.
    mockServer.verify();
  }

  @Test
  @DisplayName("Issue #188: A resolver returning no addresses fails closed (TIMED_OUT)")
  void emptyResolutionFailsClosed() {
    ParticipantClient emptyResolution =
        new ParticipantClient(restClientBuilder.build(), false) {
          @Override
          InetAddress[] resolveHostAddresses(String host) {
            return new InetAddress[0];
          }
        };

    PaymentCallOutcome outcome =
        emptyResolution.applyLeg("http://bank-a:9001", "idemp-key-r7", leg("tx-r7"));

    assertThat(outcome.status()).isEqualTo(CallStatus.TIMED_OUT);
    assertThat(outcome.errorMessage()).contains("Participant host resolved to no addresses");

    assertThatThrownBy(
            () -> emptyResolution.queryLegStatus("http://bank-a:9001", "tx-r7", "CREDIT"))
        .isInstanceOf(ResourceAccessException.class)
        .hasMessageContaining("Participant host resolved to no addresses");

    mockServer.verify();
  }

  @Test
  @DisplayName("Issue #188: A target URL without a parseable host is rejected before any request")
  void urlWithoutParseableHostIsRejected() {
    // An underscore makes java.net.URI treat the authority as registry-based, so getHost() is null.
    String hostlessBase = "http://bank_a:9001";
    assertThat(URI.create(hostlessBase + "/finsim/v1/payments").getHost()).isNull();

    PaymentCallOutcome outcome = client.applyLeg(hostlessBase, "idemp-key-r8", leg("tx-r8"));

    assertThat(outcome.status()).isEqualTo(CallStatus.REJECTED);
    assertThat(outcome.reasonCode()).isEqualTo("ROUTING_ERROR");
    assertThat(outcome.errorMessage()).contains("no valid host");

    assertThatThrownBy(() -> client.queryLegStatus(hostlessBase, "tx-r8", "CREDIT"))
        .isInstanceOf(SecurityException.class)
        .hasMessageContaining("no valid host");

    mockServer.verify();
  }

  @Test
  @DisplayName(
      "Issue #338: queryAtmDispenseStatus rejects empty 2xx, unrelated 404, malformed JSON, and mismatched identity/amounts")
  void queryAtmDispenseStatusRejectsInconclusiveAndMismatchedReplies() {
    String url = "http://localhost:9005/finsim/v1/atm/dispenses/tx-atm-338";

    // Empty 200
    mockServer.expect(requestTo(url)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));
    assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
        .isInstanceOf(ParticipantClient.IndeterminateAtmStatusException.class);
    mockServer.verify();
    mockServer.reset();

    // 204 No Content
    mockServer.expect(requestTo(url)).andRespond(withStatus(HttpStatus.NO_CONTENT));
    assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
        .isInstanceOf(ParticipantClient.IndeterminateAtmStatusException.class);
    mockServer.verify();
    mockServer.reset();

    // Malformed JSON
    mockServer
        .expect(requestTo(url))
        .andRespond(withSuccess("{not-json", MediaType.APPLICATION_JSON));
    assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
        .isInstanceOf(RestClientException.class);
    mockServer.verify();
    mockServer.reset();

    // Unrelated 404 (not LEG_NOT_FOUND)
    mockServer
        .expect(requestTo(url))
        .andRespond(
            withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\":\"NOT_FOUND\",\"message\":\"route missing\"}"));
    assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
        .isInstanceOf(ParticipantClient.IndeterminateAtmStatusException.class);
    mockServer.verify();
    mockServer.reset();

    // Invalid payloads: wrong txId, missing terminalId, wrong provenance, bad amounts, UNKNOWN
    for (String badJson :
        List.of(
            """
            {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"wrong-tx","currency":"USD","requestedAmount":"200.00","dispensedAmount":"200.00","unfulfilledAmount":"0.00","status":"DISPENSED","provenance":"SYNTHETIC"}""",
            """
            {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"","transactionId":"tx-atm-338","currency":"USD","requestedAmount":"200.00","dispensedAmount":"200.00","unfulfilledAmount":"0.00","status":"DISPENSED","provenance":"SYNTHETIC"}""",
            """
            {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"tx-atm-338","currency":"USD","requestedAmount":"200.00","dispensedAmount":"200.00","unfulfilledAmount":"0.00","status":"DISPENSED","provenance":"LIVE"}""",
            """
            {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"tx-atm-338","currency":"USD","requestedAmount":"200.00","dispensedAmount":"150.00","unfulfilledAmount":"100.00","status":"PARTIALLY_DISPENSED","provenance":"SYNTHETIC"}""",
            """
            {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"tx-atm-338","currency":"USD","requestedAmount":"200.00","dispensedAmount":"0.00","unfulfilledAmount":"200.00","status":"UNKNOWN","provenance":"SYNTHETIC"}""")) {
      mockServer
          .expect(requestTo(url))
          .andRespond(withSuccess(badJson, MediaType.APPLICATION_JSON));
      assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
          .isInstanceOf(ParticipantClient.IndeterminateAtmStatusException.class);
      mockServer.verify();
      mockServer.reset();
    }

    // 503 Unavailable propagates
    mockServer.expect(requestTo(url)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
    assertThatThrownBy(() -> client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338"))
        .isInstanceOf(RestClientException.class);
    mockServer.verify();
    mockServer.reset();

    // Contractual 404 LEG_NOT_FOUND returns Optional.empty()
    mockServer
        .expect(requestTo(url))
        .andRespond(
            withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\":\"LEG_NOT_FOUND\",\"message\":\"dispense not found\"}"));
    assertThat(client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338")).isEmpty();
    mockServer.verify();
    mockServer.reset();

    // Valid 200 DISPENSED returns matching payload
    mockServer
        .expect(requestTo(url))
        .andRespond(
            withSuccess(
                """
                {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"tx-atm-338","currency":"USD","requestedAmount":"200.00","dispensedAmount":"200.00","unfulfilledAmount":"0.00","status":"DISPENSED","provenance":"SYNTHETIC"}""",
                MediaType.APPLICATION_JSON));
    var valid = client.queryAtmDispenseStatus("http://localhost:9005", "tx-atm-338");
    assertThat(valid).isPresent();
    assertThat(valid.get().status()).isEqualTo("DISPENSED");
    mockServer.verify();
  }

  /**
   * Two real loopback HTTP servers: a redirector that answers every request with the configured 3xx
   * status pointing at a second server, and that second server which counts how often it is hit. If
   * the client ever followed the redirect, {@code targetHits} would be non-zero.
   */
  private record RedirectFixture(
      HttpServer redirector,
      HttpServer target,
      AtomicInteger redirectorHits,
      AtomicInteger targetHits) {

    static RedirectFixture start(int redirectStatus) throws IOException {
      AtomicInteger redirectorHits = new AtomicInteger();
      AtomicInteger targetHits = new AtomicInteger();

      HttpServer target =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      target.createContext(
          "/",
          exchange -> {
            targetHits.incrementAndGet();
            byte[] body =
                "{\"status\":\"COMPLETED\",\"participantReference\":\"SHOULD-NOT-BE-REACHED\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });

      String location = "http://127.0.0.1:" + target.getAddress().getPort() + "/hit";
      HttpServer redirector =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      redirector.createContext(
          "/",
          exchange -> {
            redirectorHits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(redirectStatus, -1);
            exchange.close();
          });

      target.start();
      redirector.start();
      return new RedirectFixture(redirector, target, redirectorHits, targetHits);
    }

    String redirectorBase() {
      return "http://127.0.0.1:" + redirector.getAddress().getPort();
    }

    void stop() {
      redirector.stop(0);
      target.stop(0);
    }
  }
}
