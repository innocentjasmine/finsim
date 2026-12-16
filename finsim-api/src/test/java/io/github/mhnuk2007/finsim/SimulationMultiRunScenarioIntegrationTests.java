package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AccountBalanceView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.LedgerAuditReport;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.registry.Registry;
import io.github.mhnuk2007.finsim.sim.DeterministicRandom;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SimulationMultiRunScenarioIntegrationTests {

  @Value("${local.server.port}")
  int port;

  @Autowired SimulationLifecycleService lifecycleService;
  @Autowired LedgerService ledgerService;
  @Autowired VirtualClock virtualClock;
  @Autowired Registry registry;
  @Autowired JdbcTemplate jdbcTemplate;
  @MockitoBean ParticipantClient participantClient;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void configureMocks() {
    lifecycleService.resetToBaseline();
    when(participantClient.applyLeg(anyString(), anyString(), any()))
        .thenAnswer(
            inv -> {
              String legKey = inv.getArgument(1, String.class);
              return PaymentCallOutcome.completed(legKey != null ? legKey : "leg-ok");
            });
    when(participantClient.queryLegStatus(anyString(), anyString(), anyString()))
        .thenAnswer(
            inv -> {
              String legKey = inv.getArgument(1, String.class);
              String direction = inv.getArgument(2, String.class);
              return Optional.of(
                  new LegResponsePayload(
                      legKey, direction, "COMPLETED", null, "ref-" + legKey, "SYNTHETIC"));
            });
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
        BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String idempotencyKey, String jsonBody)
      throws Exception {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (jsonBody != null) {
      builder.header("Content-Type", "application/json").POST(BodyPublishers.ofString(jsonBody));
    } else {
      builder.POST(BodyPublishers.noBody());
    }
    if (idempotencyKey != null) {
      builder.header("Idempotency-Key", idempotencyKey);
    }
    return http.send(builder.build(), BodyHandlers.ofString());
  }

  @Test
  @DisplayName(
      "Issue #32 PR4: 50 consecutive randomized scenarios isolate runs, preserve history, and pass ledger audits")
  void fiftyConsecutiveRandomizedScenariosMaintainIsolationAndBalances() throws Exception {
    DeterministicRandom rng = new DeterministicRandom(20261216L);
    Set<String> seenRunIds = new HashSet<>();
    int totalTransfersExecuted = 0;

    for (int scenario = 0; scenario < 50; scenario++) {
      // 1. Reset cleanly between scenarios
      HttpResponse<String> resetRes = post("/api/v1/simulations/reset", null, null);
      assertThat(resetRes.statusCode()).isEqualTo(200);
      String runId = JsonPath.read(resetRes.body(), "$.simulationRunId");
      assertThat(seenRunIds.add(runId)).isTrue();
      assertThat(JsonPath.<String>read(resetRes.body(), "$.virtualNow"))
          .isEqualTo(Instant.EPOCH.toString());

      // Zero state leakage: no active fault rules, clock at EPOCH, fresh baseline balances
      assertThat(get("/api/v1/faults").body()).isEqualTo("[]");
      assertThat(virtualClock.pendingEventCount()).isZero();
      AccountBalanceView startA =
          ledgerService
              .findAccountBalance(runId, AccountRef.of("bank-a", "ACC-1"), "USD")
              .orElseThrow();
      AccountBalanceView startB =
          ledgerService
              .findAccountBalance(runId, AccountRef.of("bank-b", "ACC-2"), "USD")
              .orElseThrow();
      assertThat(startA.settledBalance()).isEqualByComparingTo("1000.00000000");
      assertThat(startA.reservedBalance()).isEqualByComparingTo("0.00000000");
      assertThat(startB.settledBalance()).isEqualByComparingTo("250.00000000");

      // 2. Inject 0..2 randomized fault rules
      int faultCount = rng.nextInt(3);
      for (int f = 0; f < faultCount; f++) {
        boolean isTimeout = rng.nextDouble() < 0.35;
        long seed = Math.abs(rng.nextInt(1_000_000)) + 1L;
        String faultBody =
            isTimeout
                ? "{\"target\":\"bank-b\",\"type\":\"TIMEOUT\",\"probability\":0.5,\"times\":1,\"seed\":"
                    + seed
                    + "}"
                : "{\"target\":\"bank-b\",\"type\":\"DELAY\",\"delayMs\":1,\"probability\":0.6,\"seed\":"
                    + seed
                    + "}";
        assertThat(post("/api/v1/faults", null, faultBody).statusCode()).isEqualTo(201);
      }

      // 3. Optional hold & scheduled VirtualClock advance
      boolean placeHold = rng.nextDouble() < 0.4;
      if (placeHold) {
        ledgerService.placeHold(runId, AccountRef.of("bank-a", "ACC-1"), Money.of("25.00", "USD"));
      }
      AtomicInteger timerHits = new AtomicInteger();
      if (rng.nextDouble() < 0.5) {
        virtualClock.scheduleAfter(
            Duration.ofMinutes(30), 0, "scenario-" + scenario, timerHits::incrementAndGet);
        assertThat(post("/api/v1/clock/advance", null, "{\"advanceBy\":\"PT1H\"}").statusCode())
            .isEqualTo(200);
        assertThat(timerHits.get()).isEqualTo(1);
      }

      // 4. Execute 1..3 transfers reusing identical Idempotency-Keys across all 50 scenarios
      int txCount = 1 + rng.nextInt(3);
      for (int t = 0; t < txCount; t++) {
        String amount = (5 + rng.nextInt(30)) + ".00";
        String idemKey = "multi-run-key-" + t;
        String payload =
            """
            {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
             "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
             "money":{"amount":"%s","currency":"USD"},
             "reference":"scn-%d-tx-%d"}
            """
                .formatted(amount, scenario, t);
        HttpResponse<String> txRes = post("/api/v1/networks/sandbox/transfers", idemKey, payload);
        assertThat(txRes.statusCode()).isEqualTo(201);
        totalTransfersExecuted++;

        String state = JsonPath.read(txRes.body(), "$.state");
        String txId = JsonPath.read(txRes.body(), "$.transactionId");
        if ("UNKNOWN".equals(state)) {
          HttpResponse<String> resolved =
              post("/api/v1/transfers/" + txId + "/resolve", null, null);
          assertThat(resolved.statusCode()).isEqualTo(200);
          assertThat(JsonPath.<String>read(resolved.body(), "$.state")).isEqualTo("COMPLETED");
        }
      }

      // 5. Audit double-entry ledger balance invariants for this run
      LedgerAuditReport runAudit = ledgerService.auditRunBalances(runId);
      assertThat(runAudit.balancedAcrossAllAccounts()).isTrue();
      assertThat(runAudit.discrepancies()).isEmpty();
      BigDecimal netZero =
          ledgerService.listAccountBalances(runId).stream()
              .map(AccountBalanceView::settledBalance)
              .reduce(BigDecimal.ZERO, BigDecimal::add);
      assertThat(netZero).isEqualByComparingTo(BigDecimal.ZERO);

      // 6. Periodically snapshot mid-run, mutate, restore, and audit restored run too
      if (scenario % 10 == 0) {
        AccountBalanceView expectedSnapA =
            ledgerService
                .findAccountBalance(runId, AccountRef.of("bank-a", "ACC-1"), "USD")
                .orElseThrow();
        HttpResponse<String> snapRes =
            post("/api/v1/simulations/snapshots", null, "{\"name\":\"scn-snap-" + scenario + "\"}");
        assertThat(snapRes.statusCode()).isEqualTo(201);
        String snapshotId = JsonPath.read(snapRes.body(), "$.snapshotId");
        String expectedTime = JsonPath.read(snapRes.body(), "$.virtualTimestamp");

        // Post-snapshot mutation
        post(
            "/api/v1/networks/sandbox/transfers",
            "post-snap-key-" + scenario,
            """
            {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
             "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
             "money":{"amount":"12.00","currency":"USD"},
             "reference":"extra"}
            """);
        post("/api/v1/clock/advance", null, "{\"advanceBy\":\"PT30M\"}");

        HttpResponse<String> restoreRes =
            post("/api/v1/simulations/snapshots/" + snapshotId + "/restore", null, null);
        assertThat(restoreRes.statusCode()).isEqualTo(200);
        String restoredRunId = JsonPath.read(restoreRes.body(), "$.simulationRunId");
        assertThat(seenRunIds.add(restoredRunId)).isTrue();
        assertThat(JsonPath.<String>read(restoreRes.body(), "$.virtualNow"))
            .isEqualTo(expectedTime);

        AccountBalanceView restoredA =
            ledgerService
                .findAccountBalance(restoredRunId, AccountRef.of("bank-a", "ACC-1"), "USD")
                .orElseThrow();
        assertThat(restoredA.settledBalance()).isEqualByComparingTo(expectedSnapA.settledBalance());
        assertThat(restoredA.reservedBalance())
            .isEqualByComparingTo(expectedSnapA.reservedBalance());
        assertThat(ledgerService.auditRunBalances(restoredRunId).balancedAcrossAllAccounts())
            .isTrue();
      }
    }

    // 7. Verify all 50 scenarios persisted append-only history without truncation or registry loss
    Integer distinctTransferRuns =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(DISTINCT simulation_run_id) FROM transfers WHERE idempotency_key = 'multi-run-key-0'",
            Integer.class);
    assertThat(distinctTransferRuns).isEqualTo(50);

    Integer totalSavedTransfers =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM transfers WHERE idempotency_key LIKE 'multi-run-key-%'",
            Integer.class);
    assertThat(totalSavedTransfers).isEqualTo(totalTransfersExecuted);

    assertThat(registry.network("sandbox").id()).isEqualTo("sandbox");
    assertThat(registry.institution("bank-a").id()).isEqualTo("bank-a");
    assertThat(registry.institution("bank-b").id()).isEqualTo("bank-b");
  }

  @Test
  @DisplayName(
      "Issue #32 PR4: Equivalent seeds and restored snapshots produce identical fault and balance sequences")
  void equivalentSeedsFromRestoredSnapshotProduceIdenticalOutcomes() throws Exception {
    post("/api/v1/simulations/reset", null, null);
    post("/api/v1/clock/advance", null, "{\"advanceBy\":\"PT1H\"}");
    assertThat(
            post(
                    "/api/v1/faults",
                    null,
                    "{\"target\":\"bank-b\",\"type\":\"TIMEOUT\",\"probability\":0.5,\"seed\":987654}")
                .statusCode())
        .isEqualTo(201);

    HttpResponse<String> snapRes =
        post("/api/v1/simulations/snapshots", null, "{\"name\":\"deterministic-replay-base\"}");
    assertThat(snapRes.statusCode()).isEqualTo(201);
    String snapId = JsonPath.read(snapRes.body(), "$.snapshotId");

    List<String> firstStates = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      HttpResponse<String> res =
          post(
              "/api/v1/networks/sandbox/transfers",
              "det-key-" + i,
              """
              {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
               "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
               "money":{"amount":"15.00","currency":"USD"},
               "reference":"det-seq"}
              """);
      firstStates.add(JsonPath.read(res.body(), "$.state"));
    }

    HttpResponse<String> restoreRes =
        post("/api/v1/simulations/snapshots/" + snapId + "/restore", null, null);
    assertThat(restoreRes.statusCode()).isEqualTo(200);
    String restoredRunId = JsonPath.read(restoreRes.body(), "$.simulationRunId");

    List<String> replayStates = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      HttpResponse<String> res =
          post(
              "/api/v1/networks/sandbox/transfers",
              "det-key-" + i,
              """
              {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
               "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
               "money":{"amount":"15.00","currency":"USD"},
               "reference":"det-seq"}
              """);
      replayStates.add(JsonPath.read(res.body(), "$.state"));
    }

    assertThat(replayStates).containsExactlyElementsOf(firstStates);
    assertThat(ledgerService.auditRunBalances(restoredRunId).balancedAcrossAllAccounts()).isTrue();
  }
}
