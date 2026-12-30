package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.authorization.AuthorizationSnapshotParticipant;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.faults.FaultRuleDto;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AccountBalanceView;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.registry.Registry;
import io.github.mhnuk2007.finsim.sim.DeterministicRandom;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultDecision;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationBusyException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIncompatibleException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotNotFoundException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleState;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshotParticipant;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.AdvanceClockRequest;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationSnapshotSummary;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationStatusResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationTransitionResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.simulation.VirtualClockService;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationAdvisoryLock;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import io.github.mhnuk2007.finsim.transfer.TransferService.TransferExecutionResult;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SimulationLifecyclePersistenceIntegrationTests {

  @Value("${local.server.port}")
  int port;

  @Autowired SimulationLifecycleService lifecycleService;
  @Autowired VirtualClockService clockService;
  @Autowired VirtualClock virtualClock;
  @Autowired FaultService faultService;
  @Autowired LedgerService ledgerService;
  @Autowired TransferService transferService;
  @Autowired Registry registry;
  @Autowired JdbcTemplate jdbcTemplate;

  @MockitoBean ParticipantClient participantClient;
  @MockitoSpyBean AuthorizationSnapshotParticipant authorizationParticipant;
  @MockitoSpyBean VirtualClockSnapshotParticipant clockParticipant;
  @MockitoSpyBean SimulationAdvisoryLock advisoryLock;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetBetweenTests() {
    doCallRealMethod().when(advisoryLock).acquireInTransaction();
    doCallRealMethod().when(clockParticipant).prepareRestore(any());
    doCallRealMethod().when(clockParticipant).commit(any());
    lifecycleService.resetToBaseline();
    when(participantClient.applyLeg(anyString(), anyString(), any()))
        .thenAnswer(
            inv -> {
              String legKey = inv.getArgument(1, String.class);
              String legTx = legKey != null ? legKey : "leg-" + UUID.randomUUID();
              return PaymentCallOutcome.completed(legTx);
            });
  }

  private HttpResponse<String> postJson(String path, String idempotencyKey, String body)
      throws Exception {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body));
    if (idempotencyKey != null) {
      builder.header("Idempotency-Key", idempotencyKey);
    }
    return http.send(builder.build(), BodyHandlers.ofString());
  }

  private static CreateTransferRequest transferRequest(String amount, String reference) {
    return new CreateTransferRequest(
        new AccountRefDto("bank-a", "ACC-1"),
        new AccountRefDto("bank-b", "ACC-2"),
        new MoneyDto(amount, "USD"),
        reference);
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Startup baseline opens FIXTURE_EQUITY balances and persists simulation_state")
  void baselineRunInitializationPersistsActiveStateAndLedger() {
    SimulationStatusResponse status = lifecycleService.status();
    assertThat(status.lifecycleStatus()).isEqualTo(SimulationLifecycleState.ACTIVE);
    assertThat(status.activeRunId()).startsWith("run-");

    Map<String, Object> row =
        jdbcTemplate.queryForMap("SELECT * FROM simulation_state WHERE id = 1");
    assertThat(row.get("active_run_id")).isEqualTo(status.activeRunId());
    assertThat(row.get("lifecycle_status")).isEqualTo("ACTIVE");
    assertThat(row.get("boot_id")).isEqualTo(status.bootId());

    AccountBalanceView accA =
        ledgerService
            .findAccountBalance(status.activeRunId(), AccountRef.of("bank-a", "ACC-1"), "USD")
            .orElseThrow();
    AccountBalanceView accB =
        ledgerService
            .findAccountBalance(status.activeRunId(), AccountRef.of("bank-b", "ACC-2"), "USD")
            .orElseThrow();
    assertThat(accA.settledBalance()).isEqualByComparingTo("1000.00000000");
    assertThat(accB.settledBalance()).isEqualByComparingTo("250.00000000");
    assertThat(ledgerService.auditRunBalances(status.activeRunId()).balancedAcrossAllAccounts())
        .isTrue();
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Capture & restore isolates runs, replays deterministic PRNG/clock/holds, and preserves audit history")
  void captureAndRestoreReproducesDeterministicStateAndIsolatesIdempotencyKeys() {
    String initialRunId = lifecycleService.status().activeRunId();

    // Advance virtual time, place a ledger hold, schedule a delayed clock event, and register
    // seeded
    // probabilistic fault
    clockService.advance(new AdvanceClockRequest("PT30M", null));
    Instant snapshotVirtualTime = virtualClock.now();
    AtomicInteger scheduledHits = new AtomicInteger();
    virtualClock.scheduleAfter(
        Duration.ofHours(1), 0, "delayed-settlement", scheduledHits::incrementAndGet);

    FaultRuleDto rule =
        faultService.register(
            new FaultRuleDto(
                null,
                "bank-b",
                FaultType.DELAY,
                5,
                0.5,
                null,
                777123L,
                "CREDIT",
                FaultBehavior.BEFORE_PROCESSING));
    // Advance PRNG once before snapshot
    FaultDecision preSnapDecision = faultService.evaluateOutboundCall("bank-b", "CREDIT");
    assertThat(preSnapDecision).isNotNull();

    // Execute transfer and reserve a hold before capture
    TransferExecutionResult firstTx =
        transferService.executeTransfer(
            "sandbox", "idem-before-snap", transferRequest("50.00", "before"));
    assertThat(firstTx.transfer().getState()).isEqualTo(TransferState.COMPLETED);
    ledgerService.placeHold(
        initialRunId, AccountRef.of("bank-a", "ACC-1"), Money.of("100.00", "USD"));

    SimulationSnapshotSummary snap =
        lifecycleService.captureSnapshot("checkpoint-1", "After 50 USD transfer and 100 USD hold");
    assertThat(snap.sourceRunId()).isEqualTo(initialRunId);
    assertThat(snap.virtualTimestamp()).isEqualTo(snapshotVirtualTime);
    assertThat(snap.checksumSha256()).hasSize(64);

    // Capture expected PRNG outcomes immediately after snapshot, then mutate run with extra
    // transfer, clock advance, and fault clear
    List<Boolean> expectedAfterSnapPrng = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      expectedAfterSnapPrng.add(faultService.evaluateOutboundCall("bank-b", "CREDIT").triggered());
    }
    TransferExecutionResult reusableBeforeRestore =
        transferService.executeTransfer(
            "sandbox", "idem-cross-run-reuse", transferRequest("25.00", "post-snap"));
    assertThat(reusableBeforeRestore.isReplay()).isFalse();
    clockService.advance(new AdvanceClockRequest("PT2H", null));
    assertThat(scheduledHits.get()).isEqualTo(1);
    faultService.clearAll();

    // Restore snapshot -> creates new runId, leaves historical transfer & journal rows intact
    SimulationTransitionResponse restored = lifecycleService.restoreSnapshot(snap.snapshotId());
    String restoredRunId = restored.simulationRunId();
    assertThat(restoredRunId).isNotEqualTo(initialRunId);
    assertThat(restored.lifecycleStatus()).isEqualTo(SimulationLifecycleState.ACTIVE);
    assertThat(virtualClock.now()).isEqualTo(snapshotVirtualTime);
    assertThat(virtualClock.pendingEventCount()).isEqualTo(1);

    // Restored fault rule + PRNG step reproduces exact same boolean sequence
    List<Boolean> actualRestoredPrng = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      actualRestoredPrng.add(faultService.evaluateOutboundCall("bank-b", "CREDIT").triggered());
    }
    assertThat(actualRestoredPrng).containsExactlyElementsOf(expectedAfterSnapPrng);
    assertThat(faultService.listActive())
        .extracting(FaultRuleDto::faultId)
        .containsExactly(rule.faultId());

    // Restored ledger balances reflect pre-snapshot state (1000 - 50 = 950 settled, 100 reserved)
    AccountBalanceView accARestored =
        ledgerService
            .findAccountBalance(restoredRunId, AccountRef.of("bank-a", "ACC-1"), "USD")
            .orElseThrow();
    AccountBalanceView accBRestored =
        ledgerService
            .findAccountBalance(restoredRunId, AccountRef.of("bank-b", "ACC-2"), "USD")
            .orElseThrow();
    assertThat(accARestored.settledBalance()).isEqualByComparingTo("950.00000000");
    assertThat(accARestored.reservedBalance()).isEqualByComparingTo("100.00000000");
    assertThat(accARestored.availableBalance()).isEqualByComparingTo("850.00000000");
    assertThat(accBRestored.settledBalance()).isEqualByComparingTo("300.00000000");
    assertThat(ledgerService.auditRunBalances(restoredRunId).balancedAcrossAllAccounts()).isTrue();

    // Restored scheduled event still fires on PT1H advance
    clockService.advance(new AdvanceClockRequest("PT1H", null));
    assertThat(scheduledHits.get()).isEqualTo(2);

    // Identical Idempotency-Key reused in restored run executes cleanly without 409 conflict
    TransferExecutionResult reusedInRestoredRun =
        transferService.executeTransfer(
            "sandbox", "idem-cross-run-reuse", transferRequest("25.00", "in-restored"));
    assertThat(reusedInRestoredRun.isReplay()).isFalse();
    assertThat(reusedInRestoredRun.transfer().getId())
        .isNotEqualTo(reusableBeforeRestore.transfer().getId());

    // Historical transfer and trace from prior run remain queryable
    Transfer historical = transferService.getTransfer(reusableBeforeRestore.transfer().getId());
    assertThat(historical.getState()).isEqualTo(TransferState.COMPLETED);
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Reset restores baseline balances, clears fault rules, and preserves registry config")
  void resetPreservesRegistryAndRebuildsBaseline() {
    String runBefore = lifecycleService.status().activeRunId();
    faultService.register(new FaultRuleDto(null, "bank-b", FaultType.TIMEOUT, null, 1.0, 2, null));
    clockService.advance(new AdvanceClockRequest("PT6H", null));
    transferService.executeTransfer(
        "sandbox", "idem-reset-1", transferRequest("40.00", "to-reset"));

    SimulationTransitionResponse resetResult = lifecycleService.resetToBaseline();
    assertThat(resetResult.simulationRunId()).isNotEqualTo(runBefore);
    assertThat(resetResult.lifecycleStatus()).isEqualTo(SimulationLifecycleState.ACTIVE);
    assertThat(faultService.listActive()).isEmpty();
    assertThat(virtualClock.now()).isEqualTo(Instant.EPOCH);

    AccountBalanceView accA =
        ledgerService
            .findAccountBalance(
                resetResult.simulationRunId(), AccountRef.of("bank-a", "ACC-1"), "USD")
            .orElseThrow();
    assertThat(accA.settledBalance()).isEqualByComparingTo("1000.00000000");
    assertThat(
            ledgerService
                .auditRunBalances(resetResult.simulationRunId())
                .balancedAcrossAllAccounts())
        .isTrue();

    // Registry institutions and networks survive reset
    assertThat(registry.network("sandbox").id()).isEqualTo("sandbox");
    assertThat(registry.institution("bank-a").id()).isEqualTo("bank-a");
    assertThat(registry.institution("bank-b").id()).isEqualTo("bank-b");
  }

  @Test
  void overlappingFaultsKeepRegistrationOrderCountersDrawsAndTraceAcrossRestores() {
    // Seed 42 misses twice, then triggers. Until then the earlier wildcard beats the
    // concrete stage. The credit rule belongs to a different target.
    String chance = registerFault("BANK-A", "DEBIT", FaultType.DELAY, 0.5, 1, 42L);
    String wildcard = registerFault("bank-a", null, FaultType.DELAY, 1, 2, null);
    String timeout = registerFault("bank-a", "DEBIT_SOURCE", FaultType.TIMEOUT, 1, 1, null);
    String credit = registerFault("bank-b", "CREDIT", FaultType.DELAY, 1, 1, null);
    String skipped = registerFault("bank-a", null, FaultType.TIMEOUT, 0.5, 1, 99L);
    List<String> ids = List.of(chance, wildcard, timeout, credit, skipped);
    jdbcTemplate.update("UPDATE fault_rules SET created_at = '2026-01-01T00:00:00Z'");
    // Rewrite the first row so physical scan order is no longer a proxy for registration.
    jdbcTemplate.update(
        "UPDATE fault_rules SET updated_at = CURRENT_TIMESTAMP WHERE id = ?", chance);
    String id = lifecycleService.captureSnapshot("overlap", null).snapshotId();
    assertThat(JsonPath.<List<String>>read(snapshotJson(id), "$.faultRules[*].faultId"))
        .containsExactlyElementsOf(ids);
    List<List<String>> expected =
        List.of(List.of(wildcard, credit), List.of(wildcard), List.of(chance), List.of(timeout));
    for (int replay = 0; replay < 3; replay++) {
      if (replay > 0) {
        lifecycleService.restoreSnapshot(id);
      }
      assertThat(faultService.listActive())
          .extracting(FaultRuleDto::faultId)
          .containsExactlyElementsOf(ids);
      DeterministicRandom reference = new DeterministicRandom(42L);
      for (int step = 0; step < expected.size(); step++) {
        Transfer transfer =
            transferService
                .executeTransfer(
                    "sandbox", "overlap-key-" + step, transferRequest("1.00", "overlap"))
                .transfer();
        assertThat(
                jdbcTemplate.queryForList(
                    "SELECT fault_id FROM transfer_trace_events WHERE transfer_id = ? AND kind = 'FAULT_INJECTED' ORDER BY id",
                    String.class,
                    transfer.getId()))
            .containsExactlyElementsOf(expected.get(step));
        if (step < 3) {
          reference.nextDouble();
        }
        assertThat(faultService.evaluator().snapshotState().prngStates())
            .containsOnlyKeys(chance)
            .containsEntry(chance, reference.snapshotState());
        assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT remaining_count FROM fault_rules WHERE id = ?",
                    Integer.class,
                    wildcard))
            .isEqualTo(Math.max(1 - step, 0));
      }
      assertThat(faultService.listActive())
          .extracting(FaultRuleDto::faultId)
          .containsExactly(skipped);
      assertThat(faultService.listActive().getFirst().times()).isOne();
    }

    lifecycleService.restoreSnapshot(id);
    assertThat(faultService.delete(wildcard)).isTrue();
    String appended = registerFault("bank-a", null, FaultType.DELAY, 1, 2, null);
    assertThat(faultService.listActive())
        .extracting(FaultRuleDto::faultId)
        .containsExactly(chance, timeout, credit, skipped, appended);
  }

  @Test
  void snapshotBeforeFirstDrawPreservesAnImplicitSeed() {
    String first = registerFault("bank-a", null, FaultType.TIMEOUT, 0.5, 1, null);
    registerFault("bank-a", null, FaultType.DELAY, 1, 1, null);
    String id = lifecycleService.captureSnapshot("before-first-draw", null).snapshotId();
    FaultDecision expected = faultService.evaluateOutboundCall("bank-a", "debit_source");
    FaultEvaluator.SnapshotState after = faultService.evaluator().snapshotState();
    assertThat(after.prngStates().get(first).drawIndex()).isOne();
    lifecycleService.restoreSnapshot(id);
    assertThat(faultService.evaluateOutboundCall("bank-a", "debit_source")).isEqualTo(expected);
    assertThat(faultService.evaluator().snapshotState()).isEqualTo(after);
  }

  private String registerFault(
      String target, String stage, FaultType type, double probability, int times, Long seed) {
    return faultService
        .register(
            new FaultRuleDto(
                null,
                target,
                type,
                type == FaultType.DELAY ? 1 : null,
                probability,
                times,
                seed,
                stage,
                FaultBehavior.BEFORE_PROCESSING))
        .faultId();
  }

  @Test
  void apiRoundTripPreservesExactMixedPrngCursor() throws Exception {
    DeterministicRandom source = new DeterministicRandom(42L);
    source.nextDouble();
    source.nextInt(10);
    FaultEvaluator evaluator = faultService.evaluator();
    // The evaluator currently calls nextDouble only. Seed the participant with a mixed history.
    evaluator.restoreState(
        new FaultEvaluator.SnapshotState(Map.of("mixed", source.snapshotState())));
    String path = "/api/v1/simulations/snapshots";
    HttpResponse<String> capture = postJson(path, null, "{\"name\":\"mixed\"}");
    assertThat(capture.statusCode()).isEqualTo(201);
    String id = JsonPath.read(capture.body(), "$.snapshotId");
    String json = snapshotJson(id);
    assertThat(JsonPath.<Integer>read(json, "$.schemaVersion")).isEqualTo(2);
    assertThat(JsonPath.<Integer>read(json, "$.faultPrngStates.mixed.version")).isEqualTo(2);
    assertThat(JsonPath.<Number>read(json, "$.faultPrngStates.mixed.cursor").longValue())
        .isEqualTo(source.snapshotState().cursor());

    evaluator.resetAll();
    HttpResponse<String> restore = postJson(path + "/" + id + "/restore", null, "");
    assertThat(restore.statusCode()).isEqualTo(200);
    DeterministicRandom.State restored = evaluator.snapshotState().prngStates().get("mixed");
    assertThat(restored).isEqualTo(source.snapshotState());
    DeterministicRandom replay = DeterministicRandom.fromState(restored);
    for (int i = 0; i < 1024; i++) {
      assertThat(replay.nextInt(1_073_741_825)).isEqualTo(source.nextInt(1_073_741_825));
      assertThat(replay.nextDouble()).isEqualTo(source.nextDouble());
    }
  }

  @Test
  void legacyPayloadResumesAfterDoubleDrawsAndRecapturesAsExactState() throws Exception {
    String id = lifecycleService.captureSnapshot("legacy", null).snapshotId();
    String legacy =
        snapshotJson(id)
            .replace("\"schemaVersion\":2", "\"schemaVersion\":1")
            .replace(
                "\"faultPrngStates\":{}",
                "\"faultPrngStates\":{\"rule\":{\"seed\":42,\"drawIndex\":1}}");
    replacePayload(id, legacy);
    lifecycleService.restoreSnapshot(id);
    DeterministicRandom.State state =
        faultService.evaluator().snapshotState().prngStates().get("rule");
    assertThat(DeterministicRandom.fromState(state).nextDouble()).isEqualTo(0.6832234717598454);
    String upgraded = snapshotJson(lifecycleService.captureSnapshot("upgraded", null).snapshotId());
    assertThat(JsonPath.<Integer>read(upgraded, "$.schemaVersion")).isEqualTo(2);
    assertThat(JsonPath.<Number>read(upgraded, "$.faultPrngStates.rule.cursor").longValue())
        .isEqualTo(state.cursor());
  }

  @Test
  void invalidPrngPayloadsFailBeforeChangingLiveState() throws Exception {
    String id = lifecycleService.captureSnapshot("invalid-prng", null).snapshotId();
    String json = snapshotJson(id);
    clockService.advance(new AdvanceClockRequest("PT5M", null));
    FaultEvaluator evaluator = faultService.evaluator();
    evaluator.restoreState(
        new FaultEvaluator.SnapshotState(Map.of("live", new DeterministicRandom.State(99L, 5))));
    FaultEvaluator.SnapshotState before = evaluator.snapshotState();
    SimulationStatusResponse status = lifecycleService.status();
    String pair = "\"seed\":42,\"drawIndex\":1";
    String exact = "{" + pair + ",\"version\":2,\"cursor\":123}";
    String template =
        json.replace("\"faultPrngStates\":{}", "\"faultPrngStates\":{\"rule\":ENTRY}");
    String v2 = template.replace("ENTRY", exact);
    String legacy = template.replace("\"schemaVersion\":2", "\"schemaVersion\":1");
    for (String incompatible :
        List.of(
            json.replace("\"schemaVersion\":2", "\"schemaVersion\":3"),
            template.replace("ENTRY", exact.replace("\"version\":2", "\"version\":3")))) {
      replacePayload(id, incompatible);
      assertThatThrownBy(() -> lifecycleService.restoreSnapshot(id))
          .isInstanceOf(SnapshotIncompatibleException.class);
    }
    for (String invalid :
        List.of(
            json.replace("\"faultPrngStates\":{}", "\"faultPrngStates\":null"),
            legacy.replace("ENTRY", exact),
            legacy.replace("ENTRY", "{" + pair + ",\"version\":null,\"cursor\":null}"),
            template.replace("ENTRY", "null"),
            template.replace("ENTRY", "{" + pair + "}"),
            template.replace("ENTRY", "{\"version\":2,\"cursor\":0}"),
            v2.replace("\"version\":2,", ""),
            v2.replace("\"version\":2", "\"version\":null"),
            v2.replace("\"version\":2", "\"version\":2,\"version\":2"),
            v2.replace("\"drawIndex\":1", "\"drawIndex\":-1"),
            v2.replace(",\"cursor\":123", ""),
            v2.replace("\"cursor\":123", "\"cursor\":123,\"extra\":0"),
            v2.replace("\"cursor\":123", "\"cursor\":281474976710656"),
            v2.replace("\"cursor\":123", "\"cursor\":1.5"),
            v2.replace("\"cursor\":123", "\"cursor\":\"123\""))) {
      replacePayload(id, invalid);
      assertThatThrownBy(() -> lifecycleService.restoreSnapshot(id))
          .as("Invalid payload %s", invalid)
          .isInstanceOf(SnapshotIntegrityException.class);
    }
    assertThat(lifecycleService.status()).isEqualTo(status);
    assertThat(evaluator.snapshotState()).isEqualTo(before);
  }

  private String snapshotJson(String id) {
    return jdbcTemplate.queryForObject(
        "SELECT payload_json FROM simulation_snapshots WHERE snapshot_id = ?", String.class, id);
  }

  private void replacePayload(String id, String json) throws Exception {
    String checksum =
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
    jdbcTemplate.update(
        "UPDATE simulation_snapshots SET payload_json = ?, checksum_sha256 = ? WHERE snapshot_id ="
            + " ?",
        json,
        checksum,
        id);
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Corrupt snapshot fails SHA-256 integrity and foreign boot snapshot fails bootId check")
  void corruptChecksumAndForeignBootSnapshotsAreRejected() throws Exception {
    SimulationSnapshotSummary snap = lifecycleService.captureSnapshot("integrity-check", null);

    // Tamper payload_json in DB -> SnapshotIntegrityException
    jdbcTemplate.update(
        "UPDATE simulation_snapshots SET payload_json = replace(payload_json, 'integrity-check', 'tampered') || ' ' WHERE snapshot_id = ?",
        snap.snapshotId());
    assertThatThrownBy(() -> lifecycleService.restoreSnapshot(snap.snapshotId()))
        .isInstanceOf(SnapshotIntegrityException.class);

    // Valid SHA-256 but foreign boot_id -> SnapshotIncompatibleException
    String foreignBootId = "boot-foreign-9999";
    String foreignPayload =
        "{\"accounts\":[],\"bootId\":\""
            + foreignBootId
            + "\",\"faultPrngStates\":{},\"faultRules\":[],\"pendingEvents\":[],"
            + "\"schemaVersion\":1,\"virtualBaseline\":\"1970-01-01T00:00:00Z\","
            + "\"virtualNextSequence\":0,\"virtualNow\":\"1970-01-01T00:00:00Z\"}";
    String checksum =
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest(foreignPayload.getBytes(StandardCharsets.UTF_8)));
    String foreignSnapId = "snap-foreign-" + UUID.randomUUID().toString().substring(0, 8);
    jdbcTemplate.update(
        "INSERT INTO simulation_snapshots (snapshot_id, name, description, source_run_id, boot_id, virtual_timestamp, payload_json, checksum_sha256, created_at) "
            + "VALUES (?, 'foreign-snap', null, 'run-old', ?, '1970-01-01T00:00:00Z', ?, ?, CURRENT_TIMESTAMP)",
        foreignSnapId,
        foreignBootId,
        foreignPayload,
        checksum);

    assertThatThrownBy(() -> lifecycleService.restoreSnapshot(foreignSnapId))
        .isInstanceOf(SnapshotIncompatibleException.class);
    assertThatThrownBy(() -> lifecycleService.restoreSnapshot("snap-does-not-exist"))
        .isInstanceOf(SnapshotNotFoundException.class);
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Pre-commit abort rolls back cleanly; post-commit failure enters FAILED_RESTORE and reset recovers")
  void preCommitAbortVsPostCommitFailedRestoreAndResetRecovery() throws Exception {
    String preRunId = lifecycleService.status().activeRunId();
    SimulationSnapshotSummary snap = lifecycleService.captureSnapshot("failure-injection", null);

    // 1. Pre-commit failure in prepareRestore leaves active run ACTIVE and unchanged
    doThrow(new IllegalStateException("injected pre-commit prepare failure"))
        .when(clockParticipant)
        .prepareRestore(any());

    assertThatThrownBy(() -> lifecycleService.restoreSnapshot(snap.snapshotId()))
        .isInstanceOf(IllegalStateException.class);
    assertThat(lifecycleService.status().activeRunId()).isEqualTo(preRunId);
    assertThat(lifecycleService.status().lifecycleStatus())
        .isEqualTo(SimulationLifecycleState.ACTIVE);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT lifecycle_status FROM simulation_state WHERE id = 1", String.class))
        .isEqualTo("ACTIVE");

    // 2. Post-commit failure during commit() enters FAILED_RESTORE on both coordinator & DB
    doCallRealMethod().when(clockParticipant).prepareRestore(any());
    doThrow(new IllegalStateException("injected post-commit participant boom"))
        .when(clockParticipant)
        .commit(any());

    assertThatThrownBy(() -> lifecycleService.restoreSnapshot(snap.snapshotId()))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThat(lifecycleService.status().lifecycleStatus())
        .isEqualTo(SimulationLifecycleState.FAILED_RESTORE);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT lifecycle_status FROM simulation_state WHERE id = 1", String.class))
        .isEqualTo("FAILED_RESTORE");

    // Mutating transfers, fault mutations & virtual clock return 500 SIMULATION_RESTORE_FAILED
    assertThatThrownBy(
            () ->
                transferService.executeTransfer(
                    "sandbox", "idem-while-failed", transferRequest("10.00", "blocked")))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThatThrownBy(() -> clockService.advance(new AdvanceClockRequest("PT1H", null)))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThatThrownBy(
            () ->
                faultService.register(
                    new FaultRuleDto(null, "bank-b", FaultType.TIMEOUT, null, 1.0, 1, null)))
        .isInstanceOf(SimulationRestoreFailedException.class);

    HttpResponse<String> clockFailedRes =
        postJson("/api/v1/clock/advance", null, "{\"advanceBy\":\"PT1H\"}");
    assertThat(clockFailedRes.statusCode()).isEqualTo(500);
    assertThat(JsonPath.<String>read(clockFailedRes.body(), "$.code"))
        .isEqualTo("SIMULATION_RESTORE_FAILED");

    HttpResponse<String> faultFailedRes =
        postJson(
            "/api/v1/faults",
            null,
            "{\"target\":\"bank-b\",\"type\":\"TIMEOUT\",\"probability\":1.0,\"times\":1}");
    assertThat(faultFailedRes.statusCode()).isEqualTo(500);
    assertThat(JsonPath.<String>read(faultFailedRes.body(), "$.code"))
        .isEqualTo("SIMULATION_RESTORE_FAILED");

    HttpResponse<String> transferFailedRes =
        postJson(
            "/api/v1/networks/sandbox/transfers",
            "idem-http-failed",
            "{\"from\":{\"institutionId\":\"bank-a\",\"accountReference\":\"ACC-1\"},"
                + "\"to\":{\"institutionId\":\"bank-b\",\"accountReference\":\"ACC-2\"},"
                + "\"money\":{\"amount\":\"10.00\",\"currency\":\"USD\"},\"reference\":\"blocked\"}");
    assertThat(transferFailedRes.statusCode()).isEqualTo(500);
    assertThat(JsonPath.<String>read(transferFailedRes.body(), "$.code"))
        .isEqualTo("SIMULATION_RESTORE_FAILED");

    String authorizationsPath = "/api/v1/authorizations";
    HttpResponse<String> authorizeFailedRes =
        postJson(
            authorizationsPath,
            "idem-auth-failed",
            """
            {
              "networkId":"sandbox",
              "from":{"institutionId":"bank-a","accountReference":"ACC-1"},
              "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
              "money":{"amount":"10.00","currency":"USD"}
            }
            """);
    HttpResponse<String> captureFailedRes =
        postJson(authorizationsPath + "/auth-test/capture", "idem-capture-failed", "{}");
    HttpResponse<String> voidFailedRes =
        postJson(authorizationsPath + "/auth-test/void", "idem-void-failed", "");
    for (HttpResponse<String> response :
        List.of(authorizeFailedRes, captureFailedRes, voidFailedRes)) {
      assertThat(response.statusCode()).isEqualTo(500);
      assertThat(JsonPath.<String>read(response.body(), "$.code"))
          .isEqualTo("SIMULATION_RESTORE_FAILED");
      assertThat(JsonPath.<String>read(response.body(), "$.message")).isNotBlank();
    }

    // Reset recovers both coordinator & DB cleanly back to ACTIVE
    doCallRealMethod().when(clockParticipant).commit(any());
    SimulationTransitionResponse recovered = lifecycleService.resetToBaseline();
    assertThat(recovered.lifecycleStatus()).isEqualTo(SimulationLifecycleState.ACTIVE);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT lifecycle_status FROM simulation_state WHERE id = 1", String.class))
        .isEqualTo("ACTIVE");

    TransferExecutionResult afterRecovery =
        transferService.executeTransfer(
            "sandbox", "idem-after-recovery", transferRequest("10.00", "recovered"));
    assertThat(afterRecovery.transfer().getState()).isEqualTo(TransferState.COMPLETED);
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: captureSnapshot holds exclusive quiescence around PostgreSQL reads and rejects concurrent faults/clock/transfers with 409 SIMULATION_BUSY")
  void captureSnapshotHoldsExclusiveDrainAcrossDbPersistence() throws Exception {
    CountDownLatch enteredDbCapture = new CountDownLatch(1);
    CountDownLatch releaseDbCapture = new CountDownLatch(1);
    doAnswer(
            inv -> {
              Object res = inv.callRealMethod();
              enteredDbCapture.countDown();
              assertThat(releaseDbCapture.await(5, TimeUnit.SECONDS)).isTrue();
              return res;
            })
        .when(advisoryLock)
        .acquireInTransaction();

    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<SimulationSnapshotSummary> captureFuture =
          pool.submit(() -> lifecycleService.captureSnapshot("exclusive-db-window", null));

      assertThat(enteredDbCapture.await(5, TimeUnit.SECONDS)).isTrue();

      HttpResponse<String> busyTransfer =
          postJson(
              "/api/v1/networks/sandbox/transfers",
              "idem-during-snap",
              "{\"from\":{\"institutionId\":\"bank-a\",\"accountReference\":\"ACC-1\"},"
                  + "\"to\":{\"institutionId\":\"bank-b\",\"accountReference\":\"ACC-2\"},"
                  + "\"money\":{\"amount\":\"10.00\",\"currency\":\"USD\"},\"reference\":\"busy\"}");
      assertThat(busyTransfer.statusCode()).isEqualTo(409);
      assertThat(JsonPath.<String>read(busyTransfer.body(), "$.code")).isEqualTo("SIMULATION_BUSY");

      HttpResponse<String> busyClock =
          postJson("/api/v1/clock/advance", null, "{\"advanceBy\":\"PT1H\"}");
      assertThat(busyClock.statusCode()).isEqualTo(409);
      assertThat(JsonPath.<String>read(busyClock.body(), "$.code")).isEqualTo("SIMULATION_BUSY");

      HttpResponse<String> busyFault =
          postJson(
              "/api/v1/faults",
              null,
              "{\"target\":\"bank-b\",\"type\":\"TIMEOUT\",\"probability\":1.0,\"times\":1}");
      assertThat(busyFault.statusCode()).isEqualTo(409);
      assertThat(JsonPath.<String>read(busyFault.body(), "$.code")).isEqualTo("SIMULATION_BUSY");

      releaseDbCapture.countDown();
      SimulationSnapshotSummary captured = captureFuture.get(5, TimeUnit.SECONDS);
      assertThat(captured.name()).isEqualTo("exclusive-db-window");
    } finally {
      releaseDbCapture.countDown();
      doCallRealMethod().when(advisoryLock).acquireInTransaction();
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName(
      "Issue #32 PR2: Startup initialization recovers stale RESTORE_PENDING row into fresh ACTIVE baseline")
  void startupInitializationRecoversStaleRestorePendingState() {
    jdbcTemplate.update(
        "UPDATE simulation_state SET lifecycle_status = 'RESTORE_PENDING', boot_id = 'crashed-boot', active_run_id = 'run-crashed' WHERE id = 1");

    String freshRunId = lifecycleService.initializeOnStartup();
    assertThat(freshRunId).startsWith("run-").isNotEqualTo("run-crashed");

    SimulationStatusResponse status = lifecycleService.status();
    assertThat(status.activeRunId()).isEqualTo(freshRunId);
    assertThat(status.lifecycleStatus()).isEqualTo(SimulationLifecycleState.ACTIVE);

    Map<String, Object> dbState =
        jdbcTemplate.queryForMap("SELECT * FROM simulation_state WHERE id = 1");
    assertThat(dbState.get("active_run_id")).isEqualTo(freshRunId);
    assertThat(dbState.get("lifecycle_status")).isEqualTo("ACTIVE");
    assertThat(ledgerService.auditRunBalances(freshRunId).balancedAcrossAllAccounts()).isTrue();
  }

  @Test
  void restoreStaysPendingThroughExtensionActivation() throws Exception {
    var snapshot = lifecycleService.captureSnapshot("activation-boundary", null);
    lifecycleService.resetToBaseline(); // The live source need not be the snapshot's origin.
    assertPendingUntilActivation(
        () -> lifecycleService.restoreSnapshot(snapshot.snapshotId()), true);
  }

  @Test
  void resetStaysPendingThroughParticipantCommit() throws Exception {
    assertPendingUntilActivation(lifecycleService::resetToBaseline, false);
  }

  private void assertPendingUntilActivation(
      Callable<SimulationTransitionResponse> transition, boolean restore) throws Exception {
    String source = lifecycleService.status().activeRunId();
    CountDownLatch paused = new CountDownLatch(1);
    CountDownLatch resume = new CountDownLatch(1);
    Answer<Object> stop =
        invocation -> {
          paused.countDown();
          assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
          return invocation.callRealMethod();
        };
    if (restore) {
      doAnswer(stop).when(authorizationParticipant).activateRestored(anyString(), any());
    } else {
      doAnswer(stop).when(clockParticipant).commit(any());
    }
    try (var pool = Executors.newSingleThreadExecutor()) {
      var result = pool.submit(transition);
      String target;
      try {
        assertThat(paused.await(10, TimeUnit.SECONDS)).isTrue();
        // The worker's transaction has ended. Read its commit from a separate connection.
        target = assertState("RESTORE_PENDING");
        assertThat(target).isNotEqualTo(source);
        assertThat(lifecycleService.status().activeRunId()).isEqualTo(source);
        assertThat(lifecycleService.status().draining()).isTrue();
        assertThatThrownBy(() -> clockService.advance(new AdvanceClockRequest("PT1H", null)))
            .isInstanceOf(SimulationBusyException.class);
      } finally {
        resume.countDown();
      }
      assertThat(result.get(10, TimeUnit.SECONDS).simulationRunId()).isEqualTo(target);
      assertThat(assertState("ACTIVE")).isEqualTo(target);
      assertThat(lifecycleService.status().activeRunId()).isEqualTo(target);
    }
  }

  private String assertState(String expected) {
    var row = jdbcTemplate.queryForMap("SELECT * FROM simulation_state WHERE id = 1");
    assertThat(row.get("lifecycle_status")).isEqualTo(expected);
    return (String) row.get("active_run_id");
  }

  @Test
  void delayedFailureMarkerCannotRaceRecoveryReset() throws Exception {
    String source = lifecycleService.status().activeRunId();
    var snapshot = lifecycleService.captureSnapshot("delayed-marker", null);
    doThrow(new IllegalStateException("activation failed"))
        .when(authorizationParticipant)
        .activateRestored(anyString(), any());
    CountDownLatch marking = new CountDownLatch(1);
    CountDownLatch resume = new CountDownLatch(1);
    // Pause A before acquiring the marker transaction's advisory lock. Only the drain excludes B.
    doCallRealMethod()
        .doAnswer(
            inv -> {
              marking.countDown();
              assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
              return inv.callRealMethod();
            })
        .doCallRealMethod()
        .when(advisoryLock)
        .acquireInTransaction();

    String target;
    try (var pool = Executors.newSingleThreadExecutor()) {
      var a = pool.submit(() -> lifecycleService.restoreSnapshot(snapshot.snapshotId()));
      try {
        assertThat(marking.await(10, TimeUnit.SECONDS)).isTrue();
        target = assertState("RESTORE_PENDING");
        assertThatThrownBy(lifecycleService::resetToBaseline)
            .isInstanceOf(SimulationBusyException.class);
      } finally {
        resume.countDown();
      }
      assertThatThrownBy(() -> a.get(10, TimeUnit.SECONDS))
          .hasCauseInstanceOf(SimulationRestoreFailedException.class);
    }
    assertThat(assertState("FAILED_RESTORE")).isEqualTo(target).isNotEqualTo(source);

    // An aborted recovery cannot discard A's evidence or release the mutation gate.
    doThrow(new IllegalStateException("abort reset")).when(advisoryLock).acquireInTransaction();
    assertThatThrownBy(lifecycleService::resetToBaseline).hasMessage("abort reset");
    assertThat(assertState("FAILED_RESTORE")).isEqualTo(target);
    assertMutationsBlocked();
    doCallRealMethod().when(advisoryLock).acquireInTransaction();
    var recovered = lifecycleService.resetToBaseline();
    assertThat(assertState("ACTIVE")).isEqualTo(recovered.simulationRunId()).isNotEqualTo(target);
    assertArchived(target, source, "FAILED_RESTORE");
  }

  @Test
  void failedMarkerLeavesPendingEvidenceAcrossStartup() {
    String source = lifecycleService.status().activeRunId();
    doThrow(new IllegalStateException("reset commit failed")).when(clockParticipant).commit(any());
    doCallRealMethod()
        .doThrow(new IllegalStateException("marker failed"))
        .doCallRealMethod()
        .when(advisoryLock)
        .acquireInTransaction();

    assertThatThrownBy(lifecycleService::resetToBaseline)
        .isInstanceOf(SimulationRestoreFailedException.class)
        .hasRootCauseMessage("reset commit failed")
        .satisfies(
            error ->
                assertThat(error.getSuppressed())
                    .extracting(Throwable::getMessage)
                    .containsExactly("marker failed"));
    String target = assertState("RESTORE_PENDING");
    assertThat(target).isNotEqualTo(source);
    assertMutationsBlocked();

    doThrow(new IllegalStateException("baseline unavailable"))
        .doCallRealMethod()
        .when(advisoryLock)
        .acquireInTransaction();
    assertThatThrownBy(lifecycleService::initializeOnStartup).hasMessage("baseline unavailable");
    assertThat(assertState("RESTORE_PENDING")).isEqualTo(target);
    assertMutationsBlocked();
    String fresh = lifecycleService.initializeOnStartup();
    assertThat(assertState("ACTIVE")).isEqualTo(fresh).isNotIn(source, target);
    assertArchived(target, source, "RESTORE_PENDING");
  }

  @Test
  void failedActivePublicationDoesNotOpenTheGate() {
    String source = lifecycleService.status().activeRunId();
    doCallRealMethod()
        .doThrow(new IllegalStateException("publication failed"))
        .doCallRealMethod()
        .when(advisoryLock)
        .acquireInTransaction();
    assertThatThrownBy(lifecycleService::resetToBaseline)
        .isInstanceOf(SimulationRestoreFailedException.class)
        .hasRootCauseMessage("publication failed");
    String target = assertState("FAILED_RESTORE");
    assertThat(target).isNotEqualTo(source);
    assertMutationsBlocked();
    lifecycleService.initializeOnStartup();
    assertArchived(target, source, "FAILED_RESTORE");
  }

  private void assertMutationsBlocked() {
    assertThat(lifecycleService.status().lifecycleStatus())
        .isEqualTo(SimulationLifecycleState.FAILED_RESTORE);
    assertThatThrownBy(() -> clockService.advance(new AdvanceClockRequest("PT1H", null)))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThatThrownBy(
            () ->
                transferService.executeTransfer(
                    "sandbox", "blocked-activation", transferRequest("1.00", "blocked")))
        .isInstanceOf(SimulationRestoreFailedException.class);
  }

  private void assertArchived(String target, String source, String status) {
    assertThat(
            jdbcTemplate.queryForMap(
                "SELECT * FROM simulation_interrupted_runs WHERE target_run_id = ?", target))
        .containsEntry("source_run_id", source)
        .containsEntry("lifecycle_status", status)
        .containsEntry("boot_id", lifecycleService.status().bootId());
  }

  @Test
  void pendingTransactionRollbackLeavesSourceActive() {
    String source = lifecycleService.status().activeRunId();
    interceptPendingTransaction(
        new TransactionSynchronization() {
          @Override
          public void beforeCommit(boolean readOnly) {
            throw new IllegalStateException("rollback before commit");
          }
        });
    assertThatThrownBy(lifecycleService::resetToBaseline).hasMessage("rollback before commit");
    assertThat(assertState("ACTIVE")).isEqualTo(source);
    assertThat(lifecycleService.status().activeRunId()).isEqualTo(source);
    assertThat(lifecycleService.status().lifecycleStatus())
        .isEqualTo(SimulationLifecycleState.ACTIVE);
  }

  @Test
  void exceptionAfterPendingCommitCannotReopenSource() {
    String source = lifecycleService.status().activeRunId();
    interceptPendingTransaction(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            throw new IllegalStateException("interrupted after pending commit");
          }
        });
    assertThatThrownBy(lifecycleService::resetToBaseline)
        .isInstanceOf(SimulationRestoreFailedException.class)
        .hasRootCauseMessage("interrupted after pending commit");
    String target = assertState("FAILED_RESTORE");
    assertThat(target).isNotEqualTo(source);
    assertMutationsBlocked();
    lifecycleService.resetToBaseline();
    assertArchived(target, source, "FAILED_RESTORE");
  }

  private void interceptPendingTransaction(TransactionSynchronization synchronization) {
    doAnswer(
            inv -> {
              inv.callRealMethod();
              TransactionSynchronizationManager.registerSynchronization(synchronization);
              return null;
            })
        .doCallRealMethod()
        .when(advisoryLock)
        .acquireInTransaction();
  }
}
