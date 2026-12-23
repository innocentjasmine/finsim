package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.LedgerAuditReport;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class Adr0001StubBankRecoveryIntegrationTests {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Value("${local.server.port}")
  int port;

  @Autowired FaultService faultService;
  @Autowired LedgerService ledgerService;
  @Autowired SimulationRunContext runContext;

  private final HttpClient http = HttpClient.newHttpClient();
  private final List<String> orderedStatusCalls = Collections.synchronizedList(new ArrayList<>());
  private StubBank bankA;
  private StubBank bankB;
  private String bankAId;
  private String bankBId;
  private String networkId;

  @BeforeEach
  void setUp() throws Exception {
    faultService.clearAll();
    orderedStatusCalls.clear();
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    bankAId = "stub-bank-a-" + suffix;
    bankBId = "stub-bank-b-" + suffix;
    networkId = "adr0001-net-" + suffix;

    bankA = new StubBank("bank-a", Map.of("ACC-1", new BigDecimal("1000.00")), orderedStatusCalls);
    bankB = new StubBank("bank-b", Map.of("ACC-2", new BigDecimal("500.00")), orderedStatusCalls);

    registerInstitution(bankAId, "Stub Bank A", bankA.baseUrl());
    registerInstitution(bankBId, "Stub Bank B", bankB.baseUrl());
    createNetwork(networkId, List.of(bankAId, bankBId));
  }

  @AfterEach
  void tearDown() {
    faultService.clearAll();
    if (bankA != null) {
      bankA.close();
    }
    if (bankB != null) {
      bankB.close();
    }
  }

  private JsonNode loadSharedFixture() throws IOException {
    Path direct = Path.of("contract/fixtures/adr0001-unknown-recovery-cases.json");
    Path parent = Path.of("../contract/fixtures/adr0001-unknown-recovery-cases.json");
    return MAPPER.readTree((Files.exists(direct) ? direct : parent).toFile());
  }

  @Test
  @DisplayName(
      "Issue #301: Runs shared ADR 0001 four-case recovery fixture against real Spring Boot + StubBanks")
  void executesSharedFourCaseFixtureAgainstRealStubBanks() throws Exception {
    JsonNode root = loadSharedFixture();
    JsonNode transferNode = root.path("transfer");
    String fromAcc = transferNode.path("from").path("accountReference").asText();
    String toAcc = transferNode.path("to").path("accountReference").asText();
    String amount = transferNode.path("money").path("amount").asText();
    String currency = transferNode.path("money").path("currency").asText();
    String reference = transferNode.path("reference").asText();

    for (JsonNode testCase : root.path("cases")) {
      String caseId = testCase.path("id").asText();
      faultService.clearAll();
      orderedStatusCalls.clear();
      bankA.reset(Map.of("ACC-1", new BigDecimal("1000.00")));
      bankB.reset(Map.of("ACC-2", new BigDecimal("500.00")));

      JsonNode faultNode = testCase.path("fault");
      String targetInstId = "bank-a".equals(faultNode.path("target").asText()) ? bankAId : bankBId;
      addFault(
          targetInstId,
          faultNode.path("type").asText(),
          faultNode.path("stage").asText(),
          faultNode.path("behavior").asText(),
          faultNode.path("times").asInt());

      String idemKey = "key-301-" + caseId + "-" + UUID.randomUUID();
      String payload = transferJson(bankAId, fromAcc, bankBId, toAcc, amount, currency, reference);

      HttpResponse<String> createRes = postTransfer(networkId, idemKey, payload);
      assertThat(createRes.statusCode()).as(caseId).isEqualTo(201);
      String txId = JsonPath.read(createRes.body(), "$.transactionId");

      JsonNode initialNode = testCase.path("initialTransfer");
      assertThat(JsonPath.<String>read(createRes.body(), "$.state"))
          .as(caseId)
          .isEqualTo(initialNode.path("state").asText());
      assertThat(JsonPath.<String>read(createRes.body(), "$.pendingAction"))
          .as(caseId)
          .isEqualTo(initialNode.path("pendingAction").asText());
      assertThat(bankA.balance("ACC-1"))
          .as(caseId)
          .isEqualByComparingTo(initialNode.path("balances").path("bank-a:ACC-1").asText());
      assertThat(bankB.balance("ACC-2"))
          .as(caseId)
          .isEqualByComparingTo(initialNode.path("balances").path("bank-b:ACC-2").asText());

      // Retry while UNKNOWN must return 409 RECONCILIATION_REQUIRED
      HttpResponse<String> blockedRetry = postTransfer(networkId, idemKey, payload);
      assertThat(blockedRetry.statusCode()).as(caseId).isEqualTo(409);
      assertThat(JsonPath.<String>read(blockedRetry.body(), "$.code"))
          .isEqualTo("RECONCILIATION_REQUIRED");

      // Resolve via real HTTP calls to StubBanks
      HttpResponse<String> resolveRes = postResolve(txId);
      assertThat(resolveRes.statusCode()).as(caseId).isEqualTo(200);

      JsonNode resolveNode = testCase.path("resolve");
      assertThat(JsonPath.<String>read(resolveRes.body(), "$.state"))
          .as(caseId)
          .isEqualTo(resolveNode.path("expectedState").asText());
      assertThat(JsonPath.<String>read(resolveRes.body(), "$.pendingAction"))
          .as(caseId)
          .isEqualTo(resolveNode.path("expectedPendingAction").asText());
      assertThat(JsonPath.<Boolean>read(resolveRes.body(), "$.needsManualReview"))
          .as(caseId)
          .isEqualTo(resolveNode.path("expectedNeedsManualReview").asBoolean());

      if (resolveNode.path("expectedReasonCode").isNull()) {
        assertThat((String) JsonPath.read(resolveRes.body(), "$.reasonCode")).as(caseId).isNull();
      } else {
        assertThat(JsonPath.<String>read(resolveRes.body(), "$.reasonCode"))
            .as(caseId)
            .isEqualTo(resolveNode.path("expectedReasonCode").asText());
      }
      if (resolveNode.path("expectedEmittedBy").isNull()) {
        assertThat((String) JsonPath.read(resolveRes.body(), "$.emittedBy")).as(caseId).isNull();
      } else {
        assertThat(JsonPath.<String>read(resolveRes.body(), "$.emittedBy"))
            .as(caseId)
            .isEqualTo(resolveNode.path("expectedEmittedBy").asText());
      }

      // Assert exact ordered status calls recorded by stub HTTP servers
      List<String> expectedCalls = new ArrayList<>();
      for (JsonNode c : resolveNode.path("expectedStatusCalls")) {
        expectedCalls.add(
            c.path("target").asText()
                + ":"
                + c.path("leg").asText()
                + ":"
                + c.path("httpStatus").asInt());
      }
      assertThat(orderedStatusCalls)
          .as("ordered status calls for %s", caseId)
          .containsExactlyElementsOf(expectedCalls);

      // Assert exact balances & per-leg counts
      assertThat(bankA.balance("ACC-1"))
          .as(caseId)
          .isEqualByComparingTo(resolveNode.path("expectedBalances").path("bank-a:ACC-1").asText());
      assertThat(bankB.balance("ACC-2"))
          .as(caseId)
          .isEqualByComparingTo(resolveNode.path("expectedBalances").path("bank-b:ACC-2").asText());

      JsonNode effectsNode = resolveNode.path("expectedEffects");
      assertThat(bankA.debitCount()).as(caseId).isEqualTo(effectsNode.path("debitCount").asInt());
      assertThat(bankB.creditCount()).as(caseId).isEqualTo(effectsNode.path("creditCount").asInt());
      assertThat(bankA.reversalCount())
          .as(caseId)
          .isEqualTo(effectsNode.path("reversalCount").asInt());

      // Key replay after resolution must return 200 OK and leave balances untouched
      HttpResponse<String> replayRes = postTransfer(networkId, idemKey, payload);
      assertThat(replayRes.statusCode()).as(caseId).isEqualTo(200);
      assertThat(JsonPath.<String>read(replayRes.body(), "$.transactionId")).isEqualTo(txId);
      assertThat(JsonPath.<String>read(replayRes.body(), "$.state"))
          .isEqualTo(resolveNode.path("expectedState").asText());
      assertThat(bankA.balance("ACC-1"))
          .as(caseId)
          .isEqualByComparingTo(resolveNode.path("expectedBalances").path("bank-a:ACC-1").asText());
      assertThat(bankB.balance("ACC-2"))
          .as(caseId)
          .isEqualByComparingTo(resolveNode.path("expectedBalances").path("bank-b:ACC-2").asText());
    }

    LedgerAuditReport audit = ledgerService.auditRunBalances(runContext.activeRunId());
    assertThat(audit.balancedAcrossAllAccounts()).isTrue();
    assertThat(audit.discrepancies()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"DEBIT", "CREDIT"})
  void inconclusiveQueriesNeverAuthorizeAnotherPayment(String leg) throws Exception {
    boolean debit = leg.equals("DEBIT");
    addFault(debit ? bankAId : bankBId, "TIMEOUT", leg, "RESPONSE_LOST_AFTER_PROCESSING", 1);
    HttpResponse<String> created =
        postTransfer(
            networkId,
            "key-305-" + UUID.randomUUID(),
            transferJson(bankAId, "ACC-1", bankBId, "ACC-2", "100.00", "USD", "LOST-REPLY"));
    assertThat(created.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(created.body(), "$.state")).isEqualTo("UNKNOWN");
    String id = JsonPath.read(created.body(), "$.transactionId");

    StubBank target = debit ? bankA : bankB;
    for (StatusReply reply :
        List.of(
            new StatusReply(200, ""),
            new StatusReply(204, ""),
            new StatusReply(200, "{"),
            new StatusReply(
                404,
                """
                {"code":"NOT_FOUND","message":"No such route"}
                """),
            new StatusReply(
                200,
                """
                {"transactionId":"other","direction":"%s",
                 "status":"COMPLETED","provenance":"SYNTHETIC"}
                """
                    .formatted(leg)))) {
      target.nextReply = reply;
      orderedStatusCalls.clear();
      HttpResponse<String> resolved = postResolve(id);
      assertThat(resolved.statusCode()).isEqualTo(200);
      JsonNode result = MAPPER.readTree(resolved.body());
      assertThat(result.path("state").asText()).as(reply.toString()).isEqualTo("UNKNOWN");
      assertThat(result.path("pendingAction").asText()).isEqualTo(debit ? "NONE" : "RETRY_CREDIT");
      JsonNode history = result.path("stageHistory");
      JsonNode last = history.get(history.size() - 1);
      assertThat(last.path("stage").asText()).isEqualTo(debit ? "query_debit" : "query_credit");
      assertThat(last.path("details").asText()).contains("Failed to query");
      if (debit) {
        assertThat(orderedStatusCalls).containsExactly("bank-a:DEBIT:" + reply.status());
        assertThat(bankB.postKeys).isEmpty();
      } else {
        assertThat(orderedStatusCalls)
            .containsExactly("bank-a:DEBIT:200", "bank-b:CREDIT:" + reply.status());
        assertThat(bankB.postKeys).containsExactly(id + "-credit");
      }
      assertThat(bankA.postKeys).containsExactly(id + "-debit");
      assertThat(bankA.balance("ACC-1")).isEqualByComparingTo("900.00");
      assertThat(bankB.balance("ACC-2")).isEqualByComparingTo(debit ? "500.00" : "600.00");
    }

    // Once the status is authoritative, a genuinely missing credit can be sent exactly once.
    assertThat(JsonPath.<String>read(postResolve(id).body(), "$.state")).isEqualTo("COMPLETED");
    assertThat(bankA.postKeys).containsExactly(id + "-debit");
    assertThat(bankB.postKeys).containsExactly(id + "-credit");
    assertThat(bankB.balance("ACC-2")).isEqualByComparingTo("600.00");
  }

  @Test
  @DisplayName(
      "Issue #301: StubBank covers pending ACCEPTED, 503 unavailable status, explicit AC04 refusal, and lost reversal ACK")
  void coversPendingUnavailableExplicitRefusalAndLostReversalReplyWithStubBanks() throws Exception {
    // 1. Debit RESPONSE_LOST_AFTER_PROCESSING, then 503 on DEBIT GET -> ACCEPTED on CREDIT GET ->
    // completes once
    addFault(bankAId, "TIMEOUT", "DEBIT", "RESPONSE_LOST_AFTER_PROCESSING", 1);
    bankA.nextReply =
        new StatusReply(
            503,
            """
            {"code":"UNAVAILABLE","message":"Temporary 503"}
            """);

    String idem1 = "key-301-edge-" + UUID.randomUUID();
    HttpResponse<String> created =
        postTransfer(
            networkId,
            idem1,
            transferJson(bankAId, "ACC-1", bankBId, "ACC-2", "100.00", "USD", "EDGE-PENDING"));
    assertThat(created.statusCode()).isEqualTo(201);
    String txId1 = JsonPath.read(created.body(), "$.transactionId");
    assertThat(JsonPath.<String>read(created.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(bankA.balance("ACC-1")).isEqualByComparingTo("900.00");

    // 503 on DEBIT status query leaves UNKNOWN without touching bank-b
    HttpResponse<String> unavail = postResolve(txId1);
    assertThat(unavail.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(unavail.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(bankB.creditCount()).isZero();

    // DEBIT succeeds (200 COMPLETED), CREDIT returns 200 ACCEPTED -> stays UNKNOWN (RETRY_CREDIT)
    bankB.nextReply =
        new StatusReply(
            200,
            """
            {"transactionId":"%s","direction":"CREDIT",
             "status":"ACCEPTED","provenance":"SYNTHETIC"}
            """
                .formatted(txId1));
    HttpResponse<String> pending = postResolve(txId1);
    assertThat(pending.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(pending.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(pending.body(), "$.pendingAction")).isEqualTo("RETRY_CREDIT");
    assertThat(bankB.creditCount()).isZero();

    // Final resolve: CREDIT returns 404 -> resends CREDIT -> COMPLETED 900 / 600
    HttpResponse<String> done = postResolve(txId1);
    assertThat(done.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(done.body(), "$.state")).isEqualTo("COMPLETED");
    assertThat(bankA.balance("ACC-1")).isEqualByComparingTo("900.00");
    assertThat(bankB.balance("ACC-2")).isEqualByComparingTo("600.00");
    assertThat(bankB.creditCount()).isEqualTo(1);

    // 2. Explicit credit refusal (ACC-CLOSED AC04) after lost debit ACK + lost reversal ACK
    faultService.clearAll();
    bankA.reset(Map.of("ACC-1", new BigDecimal("1000.00")));
    bankB.reset(Map.of("ACC-2", new BigDecimal("500.00")));

    addFault(bankAId, "TIMEOUT", "DEBIT", "RESPONSE_LOST_AFTER_PROCESSING", 1);
    addFault(bankAId, "TIMEOUT", "REVERSAL", "RESPONSE_LOST_AFTER_PROCESSING", 1);

    HttpResponse<String> createdRev =
        postTransfer(
            networkId,
            "key-301-rev-" + UUID.randomUUID(),
            transferJson(bankAId, "ACC-1", bankBId, "ACC-CLOSED", "100.00", "USD", "EDGE-REV"));
    assertThat(createdRev.statusCode()).isEqualTo(201);
    String txId2 = JsonPath.read(createdRev.body(), "$.transactionId");
    assertThat(JsonPath.<String>read(createdRev.body(), "$.state")).isEqualTo("UNKNOWN");

    // First resolve: DEBIT 200 -> CREDIT 404 -> resent CREDIT rejected AC04 -> reversal sent &
    // applied, reply lost
    HttpResponse<String> pendingRev = postResolve(txId2);
    assertThat(pendingRev.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(pendingRev.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(pendingRev.body(), "$.pendingAction"))
        .isEqualTo("REVERSE_DEBIT");
    assertThat(bankA.balance("ACC-1")).isEqualByComparingTo("1000.00");
    assertThat(bankA.reversalCount()).isEqualTo(1);

    // An unrelated 404 must not resend the reversal, even under the same idempotency key.
    bankA.nextReply =
        new StatusReply(
            404,
            """
            {"code":"NOT_FOUND","message":"No such route"}
            """);
    HttpResponse<String> uncertain = postResolve(txId2);
    assertThat(JsonPath.<String>read(uncertain.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(uncertain.body(), "$.pendingAction"))
        .isEqualTo("REVERSE_DEBIT");
    assertThat(bankA.postKeys).containsExactly(txId2 + "-debit", txId2 + "-rev");
    assertThat(bankB.postKeys).containsExactly(txId2 + "-credit");

    // Next resolve: queries <txId>-rev?leg=CREDIT -> 200 COMPLETED -> finalizes REJECTED without
    // double refund
    orderedStatusCalls.clear();
    HttpResponse<String> resolvedRev = postResolve(txId2);
    assertThat(resolvedRev.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(resolvedRev.body(), "$.state")).isEqualTo("REJECTED");
    assertThat(JsonPath.<String>read(resolvedRev.body(), "$.reasonCode")).isEqualTo("AC04");
    assertThat(JsonPath.<String>read(resolvedRev.body(), "$.emittedBy")).isEqualTo("DESTINATION");
    assertThat(orderedStatusCalls).containsExactly("bank-a:CREDIT:200");
    assertThat(bankA.balance("ACC-1")).isEqualByComparingTo("1000.00");
    assertThat(bankA.reversalCount()).isEqualTo(1);

    LedgerAuditReport audit = ledgerService.auditRunBalances(runContext.activeRunId());
    assertThat(audit.balancedAcrossAllAccounts()).isTrue();
    assertThat(audit.discrepancies()).isEmpty();
  }

  private void registerInstitution(String id, String name, String baseUrl) throws Exception {
    String json =
        """
        {
          "id": "%s",
          "name": "%s",
          "type": "BANK",
          "baseUrl": "%s",
          "capabilities": ["ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY"]
        }
        """
            .formatted(id, name, baseUrl);
    HttpResponse<String> res =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/institutions"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json))
                .build(),
            BodyHandlers.ofString());
    assertThat(res.statusCode()).isEqualTo(201);
  }

  private void createNetwork(String netId, List<String> members) throws Exception {
    String json =
        """
        {
          "id": "%s",
          "name": "ADR 0001 Test Network",
          "currencies": ["USD"]
        }
        """
            .formatted(netId);
    HttpResponse<String> res =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/networks"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json))
                .build(),
            BodyHandlers.ofString());
    assertThat(res.statusCode()).isEqualTo(201);

    for (String member : members) {
      HttpResponse<String> mRes =
          http.send(
              HttpRequest.newBuilder(
                      URI.create(
                          "http://localhost:" + port + "/api/v1/networks/" + netId + "/members"))
                  .header("Content-Type", "application/json")
                  .POST(BodyPublishers.ofString("{\"institutionId\":\"" + member + "\"}"))
                  .build(),
              BodyHandlers.ofString());
      assertThat(mRes.statusCode()).isEqualTo(200);
    }
  }

  private void addFault(String target, String type, String stage, String behavior, int times)
      throws Exception {
    String json =
        """
        {
          "target": "%s",
          "type": "%s",
          "stage": "%s",
          "behavior": "%s",
          "probability": 1.0,
          "times": %d
        }
        """
            .formatted(target, type, stage, behavior, times);
    HttpResponse<String> res =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/faults"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json))
                .build(),
            BodyHandlers.ofString());
    assertThat(res.statusCode()).isEqualTo(201);
  }

  private HttpResponse<String> postTransfer(String netId, String key, String json)
      throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/networks/" + netId + "/transfers"))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .POST(BodyPublishers.ofString(json))
            .build(),
        BodyHandlers.ofString());
  }

  private HttpResponse<String> postResolve(String txId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/transfers/" + txId + "/resolve"))
            .POST(BodyPublishers.noBody())
            .build(),
        BodyHandlers.ofString());
  }

  private static String transferJson(
      String fromInst,
      String fromAcc,
      String toInst,
      String toAcc,
      String amount,
      String currency,
      String ref) {
    return """
        {
          "from": { "institutionId": "%s", "accountReference": "%s" },
          "to": { "institutionId": "%s", "accountReference": "%s" },
          "money": { "amount": "%s", "currency": "%s" },
          "reference": "%s"
        }
        """
        .formatted(fromInst, fromAcc, toInst, toAcc, amount, currency, ref);
  }

  private record StatusReply(int status, String body) {}

  private static final class StubBank {
    private final String alias;
    private final List<String> orderedStatusCalls;
    private final Map<String, BigDecimal> accounts = new HashMap<>();
    private final Map<String, Map<String, Object>> idempotentResponses = new HashMap<>();
    private final Map<String, Map<String, Object>> legs = new HashMap<>();
    private final AtomicInteger debits = new AtomicInteger();
    private final AtomicInteger credits = new AtomicInteger();
    private final AtomicInteger reversals = new AtomicInteger();
    private final HttpServer server;
    private long seq;
    private volatile StatusReply nextReply;
    // Count attempts before idempotency replay can hide a duplicate POST.
    private final List<String> postKeys = Collections.synchronizedList(new ArrayList<>());

    StubBank(String alias, Map<String, BigDecimal> initial, List<String> orderedStatusCalls)
        throws IOException {
      this.alias = alias;
      this.orderedStatusCalls = orderedStatusCalls;
      this.accounts.putAll(initial);
      this.server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      this.server.createContext("/finsim/v1/payments", this::handlePayments);
      this.server.start();
    }

    String baseUrl() {
      return "http://localhost:" + server.getAddress().getPort();
    }

    synchronized void reset(Map<String, BigDecimal> initial) {
      accounts.clear();
      accounts.putAll(initial);
      idempotentResponses.clear();
      legs.clear();
      debits.set(0);
      credits.set(0);
      reversals.set(0);
      nextReply = null;
      postKeys.clear();
    }

    synchronized BigDecimal balance(String account) {
      return accounts.get(account);
    }

    int debitCount() {
      return debits.get();
    }

    int creditCount() {
      return credits.get();
    }

    int reversalCount() {
      return reversals.get();
    }

    void close() {
      server.stop(0);
    }

    @SuppressWarnings("unchecked")
    private synchronized void handlePayments(HttpExchange exchange) throws IOException {
      String path = exchange.getRequestURI().getPath();
      if ("POST".equals(exchange.getRequestMethod()) && "/finsim/v1/payments".equals(path)) {
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        postKeys.add(key);
        Map<String, Object> existing = key != null ? idempotentResponses.get(key) : null;
        if (existing != null) {
          writeJson(exchange, 200, existing);
          return;
        }

        Map<String, Object> body =
            MAPPER.readValue(exchange.getRequestBody().readAllBytes(), Map.class);
        String txId = (String) body.get("transactionId");
        String dir = (String) body.get("direction");
        String acc = (String) body.get("accountReference");
        String reversalOf = (String) body.get("reversalOf");
        BigDecimal amt =
            new BigDecimal((String) ((Map<String, Object>) body.get("money")).get("amount"));

        if ("ACC-CLOSED".equals(acc)) {
          writeJson(exchange, 422, Map.of("code", "AC04", "message", "Account is closed"));
          return;
        }

        if ("DEBIT".equals(dir)) {
          accounts.compute(acc, (k, v) -> v.subtract(amt));
          debits.incrementAndGet();
        } else {
          accounts.compute(acc, (k, v) -> v.add(amt));
          if (reversalOf != null && !reversalOf.isBlank()) {
            reversals.incrementAndGet();
          } else {
            credits.incrementAndGet();
          }
        }

        Map<String, Object> leg = new HashMap<>();
        leg.put("transactionId", txId);
        leg.put("direction", dir);
        leg.put("status", "COMPLETED");
        leg.put("participantReference", alias + "-" + (++seq));
        leg.put("provenance", "SYNTHETIC");
        legs.put(txId + ":" + dir, leg);
        if (key != null) {
          idempotentResponses.put(key, leg);
        }
        writeJson(exchange, 201, leg);
        return;
      }

      if ("GET".equals(exchange.getRequestMethod()) && path.startsWith("/finsim/v1/payments/")) {
        String txId = path.substring("/finsim/v1/payments/".length());
        String query = exchange.getRequestURI().getQuery();
        String dir = query != null && query.startsWith("leg=") ? query.substring(4) : "";

        StatusReply reply = nextReply;
        if (reply != null) {
          nextReply = null;
          orderedStatusCalls.add(alias + ":" + dir + ":" + reply.status());
          byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
          if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
          return;
        }

        Map<String, Object> leg = legs.get(txId + ":" + dir);
        if (leg == null) {
          orderedStatusCalls.add(alias + ":" + dir + ":404");
          writeJson(exchange, 404, Map.of("code", "LEG_NOT_FOUND", "message", "missing"));
          return;
        }
        orderedStatusCalls.add(alias + ":" + dir + ":200");
        writeJson(exchange, 200, leg);
        return;
      }
      writeJson(exchange, 404, Map.of("code", "NOT_FOUND", "message", "missing"));
    }

    private void writeJson(HttpExchange exchange, int status, Map<String, Object> body)
        throws IOException {
      byte[] bytes = MAPPER.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    }
  }
}
