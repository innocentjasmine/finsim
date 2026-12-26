package io.github.mhnuk2007.finsim.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PendingAction;
import io.github.mhnuk2007.finsim.core.Provenance;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.Institution;
import io.github.mhnuk2007.finsim.registry.InstitutionStatus;
import io.github.mhnuk2007.finsim.registry.InstitutionType;
import io.github.mhnuk2007.finsim.registry.Registry;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultDecision;
import io.github.mhnuk2007.finsim.sim.FaultRule;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class AtmWithdrawalOrchestratorTest {

  private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");

  private Registry registry;
  private ParticipantClient participantClient;
  private TransferPersistenceHelper persistenceHelper;
  private AtmWithdrawalRepository withdrawalRepository;
  private TransferTraceRecorder traceRecorder;
  private FaultService faultService;
  private AtmWithdrawalOrchestrator orchestrator;

  @BeforeEach
  void setUp() {
    registry = mock(Registry.class);
    participantClient = mock(ParticipantClient.class);
    persistenceHelper = mock(TransferPersistenceHelper.class);
    withdrawalRepository = mock(AtmWithdrawalRepository.class);
    traceRecorder = mock(TransferTraceRecorder.class);
    faultService = mock(FaultService.class);
    orchestrator =
        new AtmWithdrawalOrchestrator(
            registry,
            participantClient,
            persistenceHelper,
            withdrawalRepository,
            traceRecorder,
            faultService,
            null,
            Clock.fixed(NOW, ZoneOffset.UTC));

    Institution bankA =
        new Institution(
            "bank-a",
            "Bank A",
            InstitutionType.BANK,
            "http://bank-a:9001",
            Set.of(Capability.ACCOUNT_DEBIT, Capability.ACCOUNT_CREDIT, Capability.STATUS_QUERY),
            InstitutionStatus.ACTIVE,
            "SYNTHETIC");
    Institution atm01 =
        new Institution(
            "atm-01",
            "ATM 01",
            InstitutionType.ATM,
            "http://atm-01:9005",
            Set.of(Capability.CASH_DISPENSE, Capability.STATUS_QUERY),
            InstitutionStatus.ACTIVE,
            "SYNTHETIC");
    when(registry.institution("bank-a")).thenReturn(bankA);
    when(registry.institution("atm-01")).thenReturn(atm01);
  }

  @Test
  @DisplayName(
      "Issue #357: DUPLICATE_DELIVERY on query_dispense performs two status reads, records both in order, and never resends dispense")
  void duplicateDeliveryOnQueryDispensePerformsTwoReadsAndRecordsBoth() {
    String txId = "tx-atm-dup-357";
    Transfer transfer =
        Transfer.reconstitute(
            txId,
            "sandbox",
            "idem-atm-dup-357",
            TransferState.UNKNOWN,
            "atm_dispense",
            AccountRef.of("bank-a", "ACC-1"),
            AccountRef.of("atm-01", "TERMINAL"),
            Money.of("100.00", "USD"),
            "ATM-DUP",
            null,
            null,
            PendingAction.QUERY_DISPENSE,
            false,
            Provenance.SYNTHETIC,
            List.of(),
            NOW,
            NOW,
            1L);
    AtmWithdrawalEntity withdrawal =
        AtmWithdrawalEntity.initiate(txId, "atm-01", new BigDecimal("100.00"), "USD", NOW);

    FaultRule rule =
        new FaultRule(
            "flt-dup-query",
            "atm-01",
            FaultType.DUPLICATE_DELIVERY,
            null,
            1.0,
            1,
            1L,
            "QUERY_DISPENSE",
            FaultBehavior.BEFORE_PROCESSING);
    when(faultService.evaluateOutboundCall("atm-01", "query_dispense"))
        .thenReturn(FaultDecision.duplicateDelivery(rule));

    AtmDispenseResponsePayload first =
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
            "SYNTHETIC");
    AtmDispenseResponsePayload second =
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
            "SYNTHETIC");
    when(participantClient.queryAtmDispenseStatus("http://atm-01:9005", txId))
        .thenReturn(Optional.of(first))
        .thenReturn(Optional.of(second));

    Transfer resolved = orchestrator.resolve(transfer, withdrawal);

    assertThat(resolved.getState()).isEqualTo(TransferState.COMPLETED);
    verify(participantClient, times(2)).queryAtmDispenseStatus("http://atm-01:9005", txId);
    verify(participantClient, never()).dispenseCash(any(), any(), any());

    InOrder order = inOrder(traceRecorder);
    order
        .verify(traceRecorder)
        .recordFaultInjected(txId, "query_dispense", "atm-01", "flt-dup-query", NOW);
    order
        .verify(traceRecorder)
        .recordOutboundCall(
            eq(txId),
            eq("query_dispense"),
            eq("atm-01"),
            eq(Map.of("transactionId", txId)),
            eq(first),
            anyLong(),
            eq(NOW));
    order
        .verify(traceRecorder)
        .recordOutboundCall(
            eq(txId),
            eq("query_dispense"),
            eq("atm-01"),
            eq(Map.of("transactionId", txId)),
            eq(second),
            anyLong(),
            eq(NOW));
  }

  @Test
  @DisplayName(
      "Issue #343: ignores out-of-order NOT_DISPENSED and DISPENSED confirmations before debit/dispense confirmation")
  void ignoresOutOfOrderConfirmationsBeforeDebitConfirmation() {
    for (String status : List.of("NOT_DISPENSED", "DISPENSED")) {
      String txId = "tx-atm-343-" + status.toLowerCase();
      Transfer transfer =
          Transfer.reconstitute(
              txId,
              "sandbox",
              "idem-" + txId,
              TransferState.UNKNOWN,
              "debit_source",
              AccountRef.of("bank-a", "ACC-1"),
              AccountRef.of("atm-01", "TERMINAL"),
              Money.of("100.00", "USD"),
              "ATM-343",
              null,
              null,
              PendingAction.NONE,
              false,
              Provenance.SYNTHETIC,
              List.of(),
              NOW,
              NOW,
              1L);
      AtmWithdrawalEntity withdrawal =
          AtmWithdrawalEntity.initiate(txId, "atm-01", new BigDecimal("100.00"), "USD", NOW);
      String dispensed = "DISPENSED".equals(status) ? "100.00" : "0.00";
      String unfulfilled = "DISPENSED".equals(status) ? "0.00" : "100.00";

      ParticipantClient.AtmDispenseResponsePayload notice =
          new ParticipantClient.AtmDispenseResponsePayload(
              "DISPENSE_STATUS_CONFIRMED",
              "atm-01",
              txId,
              "USD",
              "100.00",
              dispensed,
              unfulfilled,
              status,
              "NOT_DISPENSED".equals(status) ? "ATM_HARDWARE_FAULT" : null,
              "SYNTHETIC");

      AtmWithdrawalEntity result = orchestrator.confirmDispense(transfer, withdrawal, notice);

      assertThat(result).isSameAs(withdrawal);
      assertThat(transfer.getState()).isEqualTo(TransferState.UNKNOWN);
      assertThat(transfer.getPendingAction()).isEqualTo(PendingAction.NONE);
      assertThat(withdrawal.hasAuthoritativeOutcome()).isFalse();
      assertThat(transfer.getStageHistory())
          .anyMatch(s -> "DISPENSE_CONFIRMATION_OUT_OF_ORDER".equals(s.stage()));
      verify(traceRecorder).recordStage(txId, "DISPENSE_CONFIRMATION_OUT_OF_ORDER", NOW);
    }

    verify(participantClient, never()).applyLeg(any(), any(), any());
    verify(participantClient, never()).dispenseCash(any(), any(), any());
    verify(withdrawalRepository, never()).save(any());
  }

  @Test
  @DisplayName(
      "Issue #343: settles valid confirmation once pendingAction is QUERY_DISPENSE and keeps identical repeat idempotent")
  void settlesValidConfirmationWhenPendingDispenseAndIsIdempotentOnRepeat() {
    String txId = "tx-atm-343-valid";
    Transfer transfer =
        Transfer.reconstitute(
            txId,
            "sandbox",
            "idem-" + txId,
            TransferState.UNKNOWN,
            "atm_dispense",
            AccountRef.of("bank-a", "ACC-1"),
            AccountRef.of("atm-01", "TERMINAL"),
            Money.of("100.00", "USD"),
            "ATM-343-OK",
            null,
            null,
            PendingAction.QUERY_DISPENSE,
            false,
            Provenance.SYNTHETIC,
            List.of(),
            NOW,
            NOW,
            1L);
    AtmWithdrawalEntity withdrawal =
        AtmWithdrawalEntity.initiate(txId, "atm-01", new BigDecimal("100.00"), "USD", NOW);
    ParticipantClient.AtmDispenseResponsePayload notice =
        new ParticipantClient.AtmDispenseResponsePayload(
            "DISPENSE_STATUS_CONFIRMED",
            "atm-01",
            txId,
            "USD",
            "100.00",
            "100.00",
            "0.00",
            "DISPENSED",
            null,
            "SYNTHETIC");

    orchestrator.confirmDispense(transfer, withdrawal, notice);
    assertThat(transfer.getState()).isEqualTo(TransferState.COMPLETED);
    assertThat(withdrawal.hasAuthoritativeOutcome()).isTrue();

    // Identical repeat is an idempotent no-op
    AtmWithdrawalEntity repeated = orchestrator.confirmDispense(transfer, withdrawal, notice);
    assertThat(repeated).isSameAs(withdrawal);
    verify(participantClient, never()).applyLeg(any(), any(), any());
  }
}
