package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalEntity;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmCallOutcome;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import io.github.mhnuk2007.finsim.transfer.internal.TransferPersistenceHelper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AtmWithdrawalIntegrationTests {

  @Value("${local.server.port}")
  int port;

  @MockitoBean ParticipantClient participantClient;
  @Autowired FaultService faultService;
  @Autowired JdbcTemplate jdbc;
  @Autowired SimulationLifecycleService lifecycle;
  @Autowired TransferPersistenceHelper persistence;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void setupAtmInstitution() throws Exception {
    faultService.clearAll();
    registerAtm("atm-01", "http://localhost:9005", "[\"CASH_DISPENSE\",\"STATUS_QUERY\"]");
    registerAtm("atm-no-status", "http://localhost:9006", "[\"CASH_DISPENSE\"]");
  }

  private void registerAtm(String id, String baseUrl, String capabilitiesJson) throws Exception {
    String body =
        """
        {"id":"%s","name":"Sample ATM %s","type":"ATM","baseUrl":"%s","capabilities":%s}"""
            .formatted(id, id, baseUrl, capabilitiesJson);
    HttpResponse<String> reg =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/institutions"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(body))
                .build(),
            BodyHandlers.ofString());
    assertThat(reg.statusCode()).isIn(200, 201);

    HttpResponse<String> member =
        http.send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/api/v1/networks/sandbox/members"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString("{\"institutionId\":\"" + id + "\"}"))
                .build(),
            BodyHandlers.ofString());
    assertThat(member.statusCode()).isIn(200, 201);
  }

  private HttpResponse<String> postWithdrawal(String key, String terminalId, String amount)
      throws Exception {
    String payload =
        """
        {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},\
        "terminalId":"%s","money":{"amount":"%s","currency":"USD"},"reference":"ATM-WD"}"""
            .formatted(terminalId, amount);
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/networks/sandbox/atm/withdrawals"))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(payload));
    if (key != null) {
      builder.header("Idempotency-Key", key);
    }
    return http.send(builder.build(), BodyHandlers.ofString());
  }

  private HttpResponse<String> postTransfer(String key, String destination, String amount)
      throws Exception {
    String payload =
        """
        {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
         "to":{"institutionId":"%s","accountReference":"TERMINAL"},
         "money":{"amount":"%s","currency":"USD"},"reference":"ATM-WD"}
        """
            .formatted(destination, amount);
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/networks/sandbox/transfers"))
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .POST(BodyPublishers.ofString(payload))
            .build(),
        BodyHandlers.ofString());
  }

  private static void assertConflict(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("IDEMPOTENCY_CONFLICT");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void operationIsPartOfReplayIdentity(boolean withdrawalFirst) throws Exception {
    String key = randomKey();
    // A real transfer may also address an account named TERMINAL.
    String destination = withdrawalFirst ? "atm-01" : "bank-b";
    when(participantClient.applyLeg(any(), any(), any()))
        .thenReturn(PaymentCallOutcome.completed("ack"));
    when(participantClient.dispenseCash(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              var request =
                  invocation.getArgument(2, ParticipantClient.AtmDispenseRequestPayload.class);
              return AtmCallOutcome.completed(
                  new AtmDispenseResponsePayload(
                      "DISPENSE_STATUS_CONFIRMED",
                      "atm-01",
                      request.transactionId(),
                      "USD",
                      "10.00",
                      "10.00",
                      "0.00",
                      "DISPENSED",
                      null,
                      "SYNTHETIC"));
            });
    var original =
        withdrawalFirst
            ? postWithdrawal(key, destination, "10.00")
            : postTransfer(key, destination, "10.00");
    assertThat(original.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(original.body(), "$.state")).isEqualTo("COMPLETED");
    String txId = JsonPath.read(original.body(), "$.transactionId");
    var before = financialEffects(txId);
    clearInvocations(participantClient);

    assertConflict(
        withdrawalFirst
            ? postTransfer(key, destination, "10.00")
            : postWithdrawal(key, destination, "10.00"));
    var replay =
        withdrawalFirst
            ? postWithdrawal(key, destination, "10.00000000")
            : postTransfer(key, destination, "10.00000000");
    assertThat(replay.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(replay.body(), "$.transactionId")).isEqualTo(txId);
    assertThat(JsonPath.<String>read(replay.body(), "$.state")).isEqualTo("COMPLETED");
    verifyNoInteractions(participantClient);
    assertThat(financialEffects(txId)).isEqualTo(before);
  }

  private Map<String, Object> financialEffects(String txId) {
    return jdbc.queryForMap(
        """
        SELECT (SELECT count(*) FROM transfers WHERE simulation_run_id = t.simulation_run_id) AS transfers,
               (SELECT count(*) FROM atm_withdrawals WHERE simulation_run_id = t.simulation_run_id) AS withdrawals,
               (SELECT count(*) FROM journal_postings WHERE simulation_run_id = t.simulation_run_id) AS postings,
               (SELECT settled_balance FROM accounts WHERE simulation_run_id = t.simulation_run_id
                  AND institution_id = 'bank-a' AND account_reference = 'ACC-1' AND currency = 'USD') AS balance
          FROM transfers t WHERE t.id = ?
        """,
        txId);
  }

  @Test
  void failedWithdrawalInsertDoesNotLeaveAReplayableTransfer() {
    String txId = "tx-" + UUID.randomUUID();
    Instant now = Instant.now();
    var transfer =
        Transfer.create(
            txId,
            "sandbox",
            randomKey(),
            new AccountRef("bank-a", "ACC-1"),
            new AccountRef("atm-01", "TERMINAL"),
            Money.of("10.00", "USD"),
            "ATM-WD",
            now);
    // Only the companion row violates the positive amount constraint.
    var invalid = AtmWithdrawalEntity.initiate(txId, "atm-01", BigDecimal.ZERO, "USD", now);

    assertThatThrownBy(() -> persistence.persistWithdrawal(transfer, invalid))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("chk_atm_withdrawals_requested_positive");
    assertThat(
            jdbc.queryForObject("SELECT count(*) FROM transfers WHERE id = ?", Integer.class, txId))
        .isZero();
  }

  @Test
  void rejectedWithdrawalOwnsTheKeyOnlyWithinItsRun() throws Exception {
    String key = randomKey();
    var rejected = postWithdrawal(key, "bank-b", "10.00");
    assertThat(rejected.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(rejected.body(), "$.state")).isEqualTo("REJECTED");
    assertConflict(postTransfer(key, "bank-b", "10.00"));
    verifyNoInteractions(participantClient);

    lifecycle.resetToBaseline();
    when(participantClient.applyLeg(any(), any(), any()))
        .thenReturn(PaymentCallOutcome.completed("ack"));
    var fresh = postTransfer(key, "bank-b", "10.00");
    assertThat(fresh.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(fresh.body(), "$.state")).isEqualTo("COMPLETED");
    assertThat(JsonPath.<String>read(fresh.body(), "$.transactionId"))
        .isNotEqualTo(JsonPath.<String>read(rejected.body(), "$.transactionId"));
  }

  private HttpResponse<String> postResolve(String txId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/transfers/" + txId + "/resolve"))
            .POST(BodyPublishers.noBody())
            .build(),
        BodyHandlers.ofString());
  }

  private HttpResponse<String> getWithdrawal(String txId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/atm/withdrawals/" + txId))
            .GET()
            .build(),
        BodyHandlers.ofString());
  }

  private HttpResponse<String> getTrace(String txId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/transfers/" + txId + "/trace"))
            .GET()
            .build(),
        BodyHandlers.ofString());
  }

  private static String randomKey() {
    return "atm-key-" + UUID.randomUUID();
  }

  @Test
  @DisplayName("Issue #33 / ADR 0002: enforces CASH_DISPENSE and STATUS_QUERY capabilities")
  void enforcesAtmCapabilitiesAtWithdrawalInitiation() throws Exception {
    // Bank lacking CASH_DISPENSE is rejected
    HttpResponse<String> bankAsAtm = postWithdrawal(randomKey(), "bank-b", "100.00");
    assertThat(bankAsAtm.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(bankAsAtm.body(), "$.state")).isEqualTo("REJECTED");
    assertThat(JsonPath.<String>read(bankAsAtm.body(), "$.reasonCode"))
        .isEqualTo("CAPABILITY_NOT_SUPPORTED");

    // ATM missing STATUS_QUERY is rejected
    HttpResponse<String> noStatus = postWithdrawal(randomKey(), "atm-no-status", "100.00");
    assertThat(noStatus.statusCode()).isEqualTo(201);
    assertThat(JsonPath.<String>read(noStatus.body(), "$.state")).isEqualTo("REJECTED");
    assertThat(JsonPath.<String>read(noStatus.body(), "$.reasonCode"))
        .isEqualTo("CAPABILITY_NOT_SUPPORTED");
  }

  @Test
  @DisplayName(
      "Issue #33 / ADR 0002: partial dispense ($80 of $200) issues $120 compensating credit with reversalOf=null")
  void partialDispenseIssuesExactCompensatingCreditAndEmitsAllTraceStages() throws Exception {
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "DEBIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.completed("deb-1"));

    when(participantClient.dispenseCash(eq("http://localhost:9005"), any(), any()))
        .thenAnswer(
            inv -> {
              var req = inv.getArgument(2, ParticipantClient.AtmDispenseRequestPayload.class);
              return AtmCallOutcome.completed(
                  new AtmDispenseResponsePayload(
                      "DISPENSE_STATUS_CONFIRMED",
                      "atm-01",
                      req.transactionId(),
                      "USD",
                      "200.00",
                      "80.00",
                      "120.00",
                      "PARTIALLY_DISPENSED",
                      "ATM_HARDWARE_FAULT",
                      "SYNTHETIC"));
            });

    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "CREDIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.completed("adj-cred-1"));

    String key = randomKey();
    HttpResponse<String> res = postWithdrawal(key, "atm-01", "200.00");
    assertThat(res.statusCode()).isEqualTo(201);
    String txId = JsonPath.read(res.body(), "$.transactionId");
    assertThat(txId.length()).isLessThanOrEqualTo(60);
    assertThat(JsonPath.<String>read(res.body(), "$.state")).isEqualTo("COMPLETED");
    assertThat(JsonPath.<String>read(res.body(), "$.provenance")).isEqualTo("SYNTHETIC");

    // Verify compensating credit sent with reversalOf = null and deterministic adjustment key
    verify(participantClient)
        .applyLeg(
            eq("http://localhost:9001"),
            eq("finsim:adjustment:" + txId + ":reversal"),
            argThat(
                p ->
                    (txId + "-adj").equals(p.transactionId())
                        && "CREDIT".equals(p.direction())
                        && "120.00".equals(p.money().amount())
                        && p.reversalOf() == null));

    // Verify atm_withdrawals read model
    HttpResponse<String> wdRes = getWithdrawal(txId);
    assertThat(wdRes.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(wdRes.body(), "$.hardwareState"))
        .isEqualTo("PARTIALLY_DISPENSED");
    assertThat(JsonPath.<String>read(wdRes.body(), "$.dispensedAmount")).isEqualTo("80.00000000");
    assertThat(JsonPath.<String>read(wdRes.body(), "$.unfulfilledAmount"))
        .isEqualTo("120.00000000");

    // Verify all 4 required trace stages
    HttpResponse<String> traceRes = getTrace(txId);
    assertThat(traceRes.statusCode()).isEqualTo(200);
    List<Map<String, Object>> events = JsonPath.read(traceRes.body(), "$.events");
    List<String> stages =
        events.stream()
            .filter(e -> "STAGE".equals(e.get("kind")))
            .map(e -> (String) e.get("stage"))
            .toList();
    assertThat(stages)
        .contains(
            "WITHDRAWAL_REQUESTED",
            "DEBIT_COMMITTED",
            "DISPENSE_STATUS_CONFIRMED",
            "COMPENSATING_CREDIT_POSTED");

    // Identical replay returns 200 without extra bank/ATM calls; conflict returns 409
    assertThat(postWithdrawal(key, "atm-01", "200.00").statusCode()).isEqualTo(200);
    assertThat(postWithdrawal(key, "atm-01", "100.00").statusCode()).isEqualTo(409);
  }

  @Test
  @DisplayName(
      "Issue #33 / ADR 0002: timeout / DIAGNOSTICS_PENDING recovers via STATUS_QUERY and never resends dispense on 404")
  void unknownTimeoutReconcilesViaStatusQueryWithoutPrematureCompensationOrResend()
      throws Exception {
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "DEBIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.completed("deb-2"));

    // 1. Timeout on ATM dispense -> UNKNOWN (QUERY_DISPENSE), zero premature compensation
    when(participantClient.dispenseCash(eq("http://localhost:9005"), any(), any()))
        .thenReturn(AtmCallOutcome.timedOut("Read timed out"));

    String key = randomKey();
    HttpResponse<String> initRes = postWithdrawal(key, "atm-01", "200.00");
    assertThat(initRes.statusCode()).isEqualTo(201);
    String txId = JsonPath.read(initRes.body(), "$.transactionId");
    assertThat(JsonPath.<String>read(initRes.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(initRes.body(), "$.pendingAction"))
        .isEqualTo("QUERY_DISPENSE");

    // Retrying while UNKNOWN is blocked with 409 RECONCILIATION_REQUIRED
    HttpResponse<String> retryBlocked = postWithdrawal(key, "atm-01", "200.00");
    assertThat(retryBlocked.statusCode()).isEqualTo(409);
    assertThat(JsonPath.<String>read(retryBlocked.body(), "$.code"))
        .isEqualTo("RECONCILIATION_REQUIRED");
    assertConflict(postTransfer(key, "atm-01", "200.00"));
    verify(participantClient, never())
        .applyLeg(eq("http://localhost:9001"), any(), argThat(p -> "CREDIT".equals(p.direction())));

    // 2. First /resolve sees DIAGNOSTICS_PENDING -> remains UNKNOWN (QUERY_DISPENSE)
    when(participantClient.queryAtmDispenseStatus("http://localhost:9005", txId))
        .thenReturn(
            Optional.of(
                new AtmDispenseResponsePayload(
                    "DISPENSE_DIAGNOSTICS_PENDING",
                    "atm-01",
                    txId,
                    "USD",
                    "200.00",
                    "0.00",
                    "200.00",
                    "DIAGNOSTICS_PENDING",
                    "ATM_HARDWARE_FAULT",
                    "SYNTHETIC")))
        .thenReturn(
            Optional.of(
                new AtmDispenseResponsePayload(
                    "DISPENSE_STATUS_CONFIRMED",
                    "atm-01",
                    txId,
                    "USD",
                    "200.00",
                    "200.00",
                    "0.00",
                    "DISPENSED",
                    null,
                    "SYNTHETIC")));

    HttpResponse<String> resolve1 = postResolve(txId);
    assertThat(JsonPath.<String>read(resolve1.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(resolve1.body(), "$.pendingAction"))
        .isEqualTo("QUERY_DISPENSE");

    // 3. Second /resolve sees DISPENSED -> completes without any compensation
    HttpResponse<String> resolve2 = postResolve(txId);
    assertThat(JsonPath.<String>read(resolve2.body(), "$.state")).isEqualTo("COMPLETED");
    verify(participantClient, never())
        .applyLeg(eq("http://localhost:9001"), any(), argThat(p -> "CREDIT".equals(p.direction())));
    verify(participantClient, times(1)).dispenseCash(eq("http://localhost:9005"), any(), any());

    // 4. Separate case: ATM 404 during /resolve never resends dispense and compensates full $200
    String key404 = randomKey();
    HttpResponse<String> init404 = postWithdrawal(key404, "atm-01", "200.00");
    String tx404 = JsonPath.read(init404.body(), "$.transactionId");
    when(participantClient.queryAtmDispenseStatus("http://localhost:9005", tx404))
        .thenReturn(Optional.empty());
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), eq("finsim:adjustment:" + tx404 + ":reversal"), any()))
        .thenReturn(PaymentCallOutcome.completed("adj-404"));

    HttpResponse<String> resolved404 = postResolve(tx404);
    assertThat(JsonPath.<String>read(resolved404.body(), "$.state")).isEqualTo("REJECTED");
    assertThat(JsonPath.<String>read(resolved404.body(), "$.reasonCode"))
        .isEqualTo("FINSIM_TIMEOUT");
    verify(participantClient, times(2)).dispenseCash(eq("http://localhost:9005"), any(), any());
  }

  @Test
  @DisplayName(
      "Issue #33 / ADR 0002: handles compensation timeout, compensation AC04 rejection, and duplicate/conflicting confirmations")
  void handlesCompensationRecoveryManualReviewAndConflictingOutcomes() throws Exception {
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "DEBIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.completed("deb-3"));

    when(participantClient.dispenseCash(eq("http://localhost:9005"), any(), any()))
        .thenAnswer(
            inv -> {
              var req = inv.getArgument(2, ParticipantClient.AtmDispenseRequestPayload.class);
              return AtmCallOutcome.completed(
                  new AtmDispenseResponsePayload(
                      "DISPENSE_STATUS_CONFIRMED",
                      "atm-01",
                      req.transactionId(),
                      "USD",
                      "200.00",
                      "80.00",
                      "120.00",
                      "PARTIALLY_DISPENSED",
                      "ATM_HARDWARE_FAULT",
                      "SYNTHETIC"));
            });

    // Compensation call times out -> UNKNOWN (COMPENSATE_UNFULFILLED)
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "CREDIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.timedOut("Credit socket timeout"));

    HttpResponse<String> res = postWithdrawal(randomKey(), "atm-01", "200.00");
    String txId = JsonPath.read(res.body(), "$.transactionId");
    assertThat(JsonPath.<String>read(res.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(res.body(), "$.pendingAction"))
        .isEqualTo("COMPENSATE_UNFULFILLED");

    // Duplicate identical confirmation returns 200 no-op without calling issuing bank again
    String sameConfirmation =
        """
        {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"%s",\
        "currency":"USD","requestedAmount":"200.00","dispensedAmount":"80.00","unfulfilledAmount":"120.00",\
        "status":"PARTIALLY_DISPENSED","reasonCode":"ATM_HARDWARE_FAULT","provenance":"SYNTHETIC"}"""
            .formatted(txId);
    HttpResponse<String> dupConfirm =
        http.send(
            HttpRequest.newBuilder(
                    URI.create(
                        "http://localhost:"
                            + port
                            + "/api/v1/atm/withdrawals/"
                            + txId
                            + "/confirmations"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(sameConfirmation))
                .build(),
            BodyHandlers.ofString());
    assertThat(dupConfirm.statusCode()).isEqualTo(200);

    // Conflicting physical confirmation -> 409 ATM_CONFLICTING_OUTCOME, manual review flagged
    String conflicting =
        """
        {"eventType":"DISPENSE_STATUS_CONFIRMED","terminalId":"atm-01","transactionId":"%s",\
        "currency":"USD","requestedAmount":"200.00","dispensedAmount":"100.00","unfulfilledAmount":"100.00",\
        "status":"PARTIALLY_DISPENSED","reasonCode":"ATM_HARDWARE_FAULT","provenance":"SYNTHETIC"}"""
            .formatted(txId);
    HttpResponse<String> conflictRes =
        http.send(
            HttpRequest.newBuilder(
                    URI.create(
                        "http://localhost:"
                            + port
                            + "/api/v1/atm/withdrawals/"
                            + txId
                            + "/confirmations"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(conflicting))
                .build(),
            BodyHandlers.ofString());
    assertThat(conflictRes.statusCode()).isEqualTo(409);
    assertThat(JsonPath.<String>read(conflictRes.body(), "$.code"))
        .isEqualTo("ATM_CONFLICTING_OUTCOME");

    HttpResponse<String> wdAfterConflict = getWithdrawal(txId);
    assertThat(JsonPath.<Boolean>read(wdAfterConflict.body(), "$.conflictingEventDetected"))
        .isTrue();
    assertThat(JsonPath.<Boolean>read(wdAfterConflict.body(), "$.needsManualReview")).isTrue();
    assertThat(JsonPath.<String>read(wdAfterConflict.body(), "$.reasonCode"))
        .isEqualTo("ATM_CONFLICTING_OUTCOME");

    // Querying adjustment leg returns REJECTED AC04 -> stays UNKNOWN + needsManualReview = true
    when(participantClient.queryLegStatus("http://localhost:9001", txId + "-adj", "CREDIT"))
        .thenReturn(
            Optional.of(
                new LegResponsePayload(
                    txId + "-adj", "CREDIT", "REJECTED", "AC04", null, "SYNTHETIC")));
    HttpResponse<String> rejectedComp = postResolve(txId);
    assertThat(JsonPath.<String>read(rejectedComp.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<Boolean>read(rejectedComp.body(), "$.needsManualReview")).isTrue();
    assertThat(JsonPath.<String>read(getWithdrawal(txId).body(), "$.reasonCode")).isEqualTo("AC04");

    // Now simulate resolution succeeding cleanly on another compensating timeout via 404 retry
    when(participantClient.applyLeg(
            eq("http://localhost:9001"), any(), argThat(p -> "CREDIT".equals(p.direction()))))
        .thenReturn(PaymentCallOutcome.timedOut("Transient timeout"))
        .thenReturn(PaymentCallOutcome.completed("adj-ok"));
    HttpResponse<String> res2 = postWithdrawal(randomKey(), "atm-01", "200.00");
    String txId2 = JsonPath.read(res2.body(), "$.transactionId");
    when(participantClient.queryLegStatus("http://localhost:9001", txId2 + "-adj", "CREDIT"))
        .thenReturn(Optional.empty());
    HttpResponse<String> resolved2 = postResolve(txId2);
    assertThat(JsonPath.<String>read(resolved2.body(), "$.state")).isEqualTo("COMPLETED");
  }

  @Test
  @DisplayName(
      "Issue #357: DUPLICATE_DELIVERY on QUERY_DISPENSE performs two idempotent status reads and records both without resending dispense")
  void duplicateDeliveryOnQueryDispenseReadsStatusTwiceAndRecordsBoth() throws Exception {
    when(participantClient.applyLeg(eq("http://localhost:9001"), any(), any()))
        .thenReturn(PaymentCallOutcome.completed("deb-dup-query"));
    when(participantClient.dispenseCash(eq("http://localhost:9005"), any(), any()))
        .thenReturn(AtmCallOutcome.timedOut("Simulated ATM dispense timeout"));

    HttpResponse<String> wdRes = postWithdrawal(randomKey(), "atm-01", "100.00");
    assertThat(wdRes.statusCode()).isEqualTo(201);
    String txId = JsonPath.read(wdRes.body(), "$.transactionId");
    assertThat(JsonPath.<String>read(wdRes.body(), "$.state")).isEqualTo("UNKNOWN");
    assertThat(JsonPath.<String>read(wdRes.body(), "$.pendingAction")).isEqualTo("QUERY_DISPENSE");

    faultService.register(
        new io.github.mhnuk2007.finsim.faults.FaultRuleDto(
            null,
            "atm-01",
            io.github.mhnuk2007.finsim.sim.FaultType.DUPLICATE_DELIVERY,
            null,
            1.0,
            1,
            null,
            "QUERY_DISPENSE",
            null));

    when(participantClient.queryAtmDispenseStatus("http://localhost:9005", txId))
        .thenReturn(
            Optional.of(
                new AtmDispenseResponsePayload(
                    "DISPENSE_DIAGNOSTICS_PENDING",
                    "atm-01",
                    txId,
                    "USD",
                    "100.00",
                    "0.00",
                    "100.00",
                    "DIAGNOSTICS_PENDING",
                    "ATM_HARDWARE_FAULT",
                    "SYNTHETIC")))
        .thenReturn(
            Optional.of(
                new AtmDispenseResponsePayload(
                    "DISPENSE_STATUS_CONFIRMED",
                    "atm-01",
                    txId,
                    "USD",
                    "100.00",
                    "100.00",
                    "0.00",
                    "DISPENSED",
                    null,
                    "SYNTHETIC")));

    HttpResponse<String> resolved = postResolve(txId);
    assertThat(resolved.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(resolved.body(), "$.state")).isEqualTo("COMPLETED");
    assertThat(faultService.listActive()).isEmpty();

    verify(participantClient, times(2)).queryAtmDispenseStatus("http://localhost:9005", txId);
    verify(participantClient, times(1)).dispenseCash(eq("http://localhost:9005"), any(), any());

    HttpResponse<String> traceRes = getTrace(txId);
    assertThat(traceRes.statusCode()).isEqualTo(200);
    List<Map<String, Object>> events = JsonPath.read(traceRes.body(), "$.events");
    int faultIndex = -1;
    List<Integer> queryCallIndices = new java.util.ArrayList<>();
    for (int i = 0; i < events.size(); i++) {
      Map<String, Object> ev = events.get(i);
      if ("FAULT_INJECTED".equals(ev.get("kind")) && "query_dispense".equals(ev.get("stage"))) {
        faultIndex = i;
      }
      if ("OUTBOUND_CALL".equals(ev.get("kind")) && "query_dispense".equals(ev.get("stage"))) {
        queryCallIndices.add(i);
      }
    }
    assertThat(faultIndex).isGreaterThanOrEqualTo(0);
    assertThat(queryCallIndices).hasSize(2);
    assertThat(queryCallIndices.get(0)).isGreaterThan(faultIndex);
    assertThat(queryCallIndices.get(1)).isGreaterThan(queryCallIndices.get(0));
    @SuppressWarnings("unchecked")
    Map<String, Object> firstResponse =
        (Map<String, Object>) events.get(queryCallIndices.get(0)).get("response");
    @SuppressWarnings("unchecked")
    Map<String, Object> secondResponse =
        (Map<String, Object>) events.get(queryCallIndices.get(1)).get("response");
    assertThat(firstResponse.get("status")).isEqualTo("DIAGNOSTICS_PENDING");
    assertThat(secondResponse.get("status")).isEqualTo("DISPENSED");
  }
}
