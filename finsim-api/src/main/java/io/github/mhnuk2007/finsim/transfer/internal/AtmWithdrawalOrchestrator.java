package io.github.mhnuk2007.finsim.transfer.internal;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.AtmDispenseStatus;
import io.github.mhnuk2007.finsim.core.DispenseConservation;
import io.github.mhnuk2007.finsim.core.Emitter;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PendingAction;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.core.ReasonCode;
import io.github.mhnuk2007.finsim.core.StageOutcome;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.InsufficientAvailableBalanceException;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.Institution;
import io.github.mhnuk2007.finsim.registry.InstitutionType;
import io.github.mhnuk2007.finsim.registry.Network;
import io.github.mhnuk2007.finsim.registry.Registry;
import io.github.mhnuk2007.finsim.registry.RegistryException;
import io.github.mhnuk2007.finsim.registry.RegistryExceptions;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultDecision;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalDtos.AtmWithdrawalRequest;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ConflictingDispenseOutcomeException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.InvalidTransferRequestException;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmCallOutcome;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.MoneyPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Orchestrates ATM withdrawals and ADR 0002 physical-before-financial reconciliation across the
 * issuing bank, ATM terminal, and compensating credit adjustments.
 */
@Component
public class AtmWithdrawalOrchestrator {

  private static final Logger log = LoggerFactory.getLogger(AtmWithdrawalOrchestrator.class);
  private static final String ATM_TERMINAL_ACCOUNT = "TERMINAL";

  private final Registry registry;
  private final ParticipantClient participantClient;
  private final TransferPersistenceHelper persistenceHelper;
  private final AtmWithdrawalRepository withdrawalRepository;
  private final TransferTraceRecorder traceRecorder;
  private final FaultService faultService;
  private final LedgerService ledgerService;
  private final Clock clock;
  private final SimulationRunContext runContext;

  @Autowired
  public AtmWithdrawalOrchestrator(
      Registry registry,
      ParticipantClient participantClient,
      TransferPersistenceHelper persistenceHelper,
      AtmWithdrawalRepository withdrawalRepository,
      TransferTraceRecorder traceRecorder,
      FaultService faultService,
      LedgerService ledgerService,
      Clock clock,
      SimulationRunContext runContext) {
    this.registry = registry;
    this.participantClient = participantClient;
    this.persistenceHelper = persistenceHelper;
    this.withdrawalRepository = withdrawalRepository;
    this.traceRecorder = traceRecorder;
    this.faultService = faultService;
    this.ledgerService = ledgerService;
    this.clock = clock;
    this.runContext = runContext;
  }

  public AtmWithdrawalOrchestrator(
      Registry registry,
      ParticipantClient participantClient,
      TransferPersistenceHelper persistenceHelper,
      AtmWithdrawalRepository withdrawalRepository,
      TransferTraceRecorder traceRecorder,
      FaultService faultService,
      LedgerService ledgerService,
      Clock clock) {
    this(
        registry,
        participantClient,
        persistenceHelper,
        withdrawalRepository,
        traceRecorder,
        faultService,
        ledgerService,
        clock,
        null);
  }

  public AtmWithdrawalOrchestrator(
      Registry registry,
      ParticipantClient participantClient,
      TransferPersistenceHelper persistenceHelper,
      AtmWithdrawalRepository withdrawalRepository,
      TransferTraceRecorder traceRecorder,
      FaultService faultService,
      Clock clock) {
    this(
        registry,
        participantClient,
        persistenceHelper,
        withdrawalRepository,
        traceRecorder,
        faultService,
        null,
        clock);
  }

  public Transfer orchestrate(
      String transactionId, String networkId, String idempotencyKey, AtmWithdrawalRequest request) {
    AccountRef from =
        new AccountRef(request.from().institutionId(), request.from().accountReference());
    AccountRef atmAccount = new AccountRef(request.terminalId(), ATM_TERMINAL_ACCOUNT);
    Money money = Money.of(request.money().amount(), request.money().currency());

    Institution fromInst;
    Institution atmInst;
    try {
      fromInst =
          registry.requireRoutable(networkId, from.institutionId(), Capability.ACCOUNT_DEBIT);
      registry.requireRoutable(networkId, from.institutionId(), Capability.ACCOUNT_CREDIT);
      atmInst = registry.requireRoutable(networkId, request.terminalId(), Capability.CASH_DISPENSE);
      registry.requireRoutable(networkId, request.terminalId(), Capability.STATUS_QUERY);
      if (atmInst.type() != InstitutionType.ATM) {
        return createAndReject(
            transactionId,
            networkId,
            idempotencyKey,
            from,
            atmAccount,
            money,
            request.reference(),
            ReasonCode.ROUTING_ERROR.code(),
            Emitter.FINSIM,
            "Target institution '%s' must be of type ATM (found %s)."
                .formatted(atmInst.id(), atmInst.type()));
      }
      Network net = registry.network(networkId);
      if (!net.currencies().contains(money.currency())) {
        return createAndReject(
            transactionId,
            networkId,
            idempotencyKey,
            from,
            atmAccount,
            money,
            request.reference(),
            ReasonCode.ROUTING_ERROR.code(),
            Emitter.FINSIM,
            "Currency " + money.currency() + " not supported on network " + networkId);
      }
    } catch (RegistryExceptions.NetworkNotFound ex) {
      throw ex;
    } catch (RegistryExceptions.CapabilityNotSupported ex) {
      return createAndReject(
          transactionId,
          networkId,
          idempotencyKey,
          from,
          atmAccount,
          money,
          request.reference(),
          ReasonCode.CAPABILITY_NOT_SUPPORTED.code(),
          Emitter.FINSIM,
          ex.getMessage());
    } catch (RegistryException ex) {
      return createAndReject(
          transactionId,
          networkId,
          idempotencyKey,
          from,
          atmAccount,
          money,
          request.reference(),
          ReasonCode.ROUTING_ERROR.code(),
          Emitter.FINSIM,
          ex.getMessage());
    }

    // Protect active authorization holds on customer accounts before external debit dispatch.
    if (ledgerService != null) {
      try {
        ledgerService.assertHoldSafeForDebit(
            SimulationRunContext.resolveRunId(runContext), from, money);
      } catch (InsufficientAvailableBalanceException ex) {
        return createAndReject(
            transactionId,
            networkId,
            idempotencyKey,
            from,
            atmAccount,
            money,
            request.reference(),
            ReasonCode.AM04.code(),
            Emitter.FINSIM,
            ex.getMessage());
      }
    }

    Instant now = clock.instant();
    Transfer transfer =
        Transfer.create(
            transactionId,
            networkId,
            idempotencyKey,
            from,
            atmAccount,
            money,
            request.reference(),
            now);
    transfer.accept("accepted", clock.instant());
    transfer.startProcessing("WITHDRAWAL_REQUESTED", clock.instant());
    persistTransfer(transfer);

    AtmWithdrawalEntity withdrawal =
        AtmWithdrawalEntity.initiate(
            SimulationRunContext.resolveRunId(runContext),
            transactionId,
            atmInst.id(),
            money.amount(),
            money.currency(),
            now);
    withdrawalRepository.save(withdrawal);

    if (traceRecorder != null) {
      traceRecorder.recordStage(transactionId, "WITHDRAWAL_REQUESTED", now);
      traceRecorder.recordStateChange(transactionId, "created", null, TransferState.CREATED, now);
      traceRecorder.recordStateChange(
          transactionId,
          "accepted",
          TransferState.CREATED,
          TransferState.ACCEPTED,
          clock.instant());
      traceRecorder.recordStateChange(
          transactionId,
          "WITHDRAWAL_REQUESTED",
          TransferState.ACCEPTED,
          TransferState.IN_PROGRESS,
          clock.instant());
    }

    // Step 1: Debit issuing bank account
    String debitKey = transactionId + "-debit";
    LegRequestPayload debitPayload =
        new LegRequestPayload(
            transactionId,
            "DEBIT",
            from.accountReference(),
            new MoneyPayload(money.amount().toPlainString(), money.currency()),
            request.reference(),
            null,
            "SYNTHETIC");

    PaymentCallOutcome debitOutcome =
        sendPaymentLeg(
            transactionId,
            "debit_source",
            fromInst.id(),
            fromInst.baseUrl(),
            debitKey,
            debitPayload);

    switch (debitOutcome.status()) {
      case REJECTED -> {
        withdrawal.updateHardwareState("NOT_ATTEMPTED", debitOutcome.reasonCode(), clock.instant());
        withdrawalRepository.save(withdrawal);
        transfer.reject(
            "debit_source",
            debitOutcome.reasonCode(),
            Emitter.SOURCE,
            debitOutcome.errorMessage(),
            clock.instant());
        recordStateChange(
            transactionId, "debit_source", TransferState.IN_PROGRESS, TransferState.REJECTED);
        persistTransfer(transfer);
        return transfer;
      }
      case TIMED_OUT -> {
        withdrawal.updateHardwareState("UNKNOWN", null, clock.instant());
        withdrawalRepository.save(withdrawal);
        transfer.markUnknown(
            "debit_source",
            PendingAction.NONE,
            false,
            debitOutcome.errorMessage(),
            clock.instant());
        recordStateChange(
            transactionId, "debit_source", TransferState.IN_PROGRESS, TransferState.UNKNOWN);
        persistTransfer(transfer);
        return transfer;
      }
      case COMPLETED -> {
        recordAtmLedgerLeg(
            transfer,
            "debit",
            JournalEntryType.STANDARD,
            from,
            LedgerService.ATM_CLEARING,
            money.amount(),
            "ATM withdrawal debit committed at " + fromInst.id());
        if (traceRecorder != null) {
          traceRecorder.recordStage(transactionId, "DEBIT_COMMITTED", clock.instant());
        }
        transfer.recordStage(
            "DEBIT_COMMITTED",
            StageOutcome.PASSED,
            "Committed DEBIT at " + fromInst.id(),
            clock.instant());
        persistTransfer(transfer);
      }
    }

    // Step 2: Command ATM physical dispense
    if (traceRecorder != null) {
      traceRecorder.recordStage(transactionId, "atm_dispense", clock.instant());
    }
    String dispenseKey = transactionId + "-dispense";
    AtmDispenseRequestPayload dispensePayload =
        new AtmDispenseRequestPayload(
            transactionId,
            atmInst.id(),
            new MoneyPayload(money.amount().toPlainString(), money.currency()),
            request.reference(),
            "SYNTHETIC");

    AtmCallOutcome atmOutcome =
        sendAtmDispense(
            transactionId,
            "atm_dispense",
            atmInst.id(),
            atmInst.baseUrl(),
            dispenseKey,
            dispensePayload);

    return applyAtmDispenseOutcome(transfer, withdrawal, fromInst, atmOutcome);
  }

  public Transfer resolve(Transfer transfer, AtmWithdrawalEntity withdrawal) {
    if (transfer.getState() != TransferState.UNKNOWN) {
      return transfer;
    }

    Institution fromInst;
    Institution atmInst;
    try {
      fromInst = registry.institution(transfer.getFrom().institutionId());
      atmInst = registry.institution(withdrawal.getTerminalId());
    } catch (Exception ex) {
      transfer.recordStage(
          "resolve",
          StageOutcome.UNKNOWN,
          "Failed to resolve institutions from registry: " + ex.getMessage(),
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    if (transfer.getPendingAction() == PendingAction.COMPENSATE_UNFULFILLED) {
      return resolvePendingCompensation(transfer, withdrawal, fromInst);
    }

    if (transfer.getPendingAction() == PendingAction.QUERY_DISPENSE) {
      return resolvePendingDispense(transfer, withdrawal, fromInst, atmInst);
    }

    // PendingAction.NONE -> debit timed out. Query issuing bank first.
    if (traceRecorder != null) {
      traceRecorder.recordStage(transfer.getId(), "query_debit", clock.instant());
    }
    Optional<LegResponsePayload> debitOpt =
        queryPaymentLegSafe(transfer.getId(), "query_debit", fromInst, transfer.getId(), "DEBIT");
    if (debitOpt == null) {
      transfer.recordStage(
          "query_debit",
          StageOutcome.UNKNOWN,
          "Debit status query failed or timed out; remains UNKNOWN",
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }
    if (debitOpt.isEmpty() || "REJECTED".equalsIgnoreCase(debitOpt.get().status())) {
      String reason =
          debitOpt.isPresent() && debitOpt.get().reasonCode() != null
              ? debitOpt.get().reasonCode()
              : ReasonCode.FINSIM_TIMEOUT.code();
      Emitter emitter = debitOpt.isPresent() ? Emitter.SOURCE : Emitter.FINSIM;
      withdrawal.recordOutcome(
          "NOT_DISPENSED",
          BigDecimal.ZERO,
          withdrawal.getRequestedAmount(),
          reason,
          clock.instant());
      withdrawalRepository.save(withdrawal);
      transfer.reject(
          "resolve", reason, emitter, "Source confirmed debit not applied", clock.instant());
      recordStateChange(transfer.getId(), "resolve", TransferState.UNKNOWN, TransferState.REJECTED);
      persistTransfer(transfer);
      return transfer;
    }
    if ("COMPLETED".equalsIgnoreCase(debitOpt.get().status())) {
      // Debit actually completed at issuing bank -> query ATM status without ever resending
      // dispense!
      recordAtmLedgerLeg(
          transfer,
          "debit",
          JournalEntryType.STANDARD,
          transfer.getFrom(),
          LedgerService.ATM_CLEARING,
          transfer.getMoney().amount(),
          "ATM withdrawal debit confirmed at " + fromInst.id());
      if (traceRecorder != null) {
        traceRecorder.recordStage(transfer.getId(), "DEBIT_COMMITTED", clock.instant());
      }
      transfer.updateResolutionStatus(PendingAction.QUERY_DISPENSE, false, clock.instant());
      persistTransfer(transfer);
      return resolvePendingDispense(transfer, withdrawal, fromInst, atmInst);
    }
    transfer.recordStage(
        "query_debit",
        StageOutcome.UNKNOWN,
        "Issuing bank reported non-terminal debit status: " + debitOpt.get().status(),
        clock.instant());
    persistTransfer(transfer);
    return transfer;
  }

  private Transfer resolvePendingDispense(
      Transfer transfer,
      AtmWithdrawalEntity withdrawal,
      Institution fromInst,
      Institution atmInst) {
    if (traceRecorder != null) {
      traceRecorder.recordStage(transfer.getId(), "query_dispense", clock.instant());
    }
    Optional<AtmDispenseResponsePayload> atmStatusOpt;
    try {
      atmStatusOpt = queryAtmStatusWithFault(transfer.getId(), atmInst);
    } catch (Exception ex) {
      transfer.recordStage(
          "query_dispense",
          StageOutcome.UNKNOWN,
          "ATM status query timed out or failed: " + ex.getMessage(),
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    // ADR 0002 safety rule: ATM 404 proves dispense never arrived -> never re-send dispense;
    // compensate full amount!
    if (atmStatusOpt.isEmpty()) {
      BigDecimal requested = withdrawal.getRequestedAmount();
      withdrawal.recordOutcome(
          AtmDispenseStatus.NOT_DISPENSED.name(),
          BigDecimal.ZERO,
          requested,
          ReasonCode.FINSIM_TIMEOUT.code(),
          clock.instant());
      withdrawalRepository.save(withdrawal);
      if (traceRecorder != null) {
        traceRecorder.recordStage(transfer.getId(), "DISPENSE_STATUS_CONFIRMED", clock.instant());
      }
      transfer.recordStage(
          "DISPENSE_STATUS_CONFIRMED",
          StageOutcome.FAILED,
          "ATM returned 404 LEG_NOT_FOUND; zero dispensed, issuing full compensation",
          clock.instant());
      return dispatchCompensationCredit(
          transfer, withdrawal, fromInst, requested, false, ReasonCode.FINSIM_TIMEOUT.code());
    }

    AtmDispenseResponsePayload payload = atmStatusOpt.get();
    DispenseConservation validated;
    try {
      if (!transfer.getId().equals(payload.transactionId())) {
        throw new IllegalArgumentException(
            "ATM dispense status transactionId '%s' does not match withdrawal '%s'"
                .formatted(payload.transactionId(), transfer.getId()));
      }
      if (!withdrawal.getTerminalId().equals(payload.terminalId())) {
        throw new IllegalArgumentException(
            "ATM dispense status terminalId '%s' does not match withdrawal terminal '%s'"
                .formatted(payload.terminalId(), withdrawal.getTerminalId()));
      }
      if (!"SYNTHETIC".equals(payload.provenance())) {
        throw new IllegalArgumentException("ATM dispense status requires SYNTHETIC provenance");
      }
      AtmDispenseStatus parsedStatus =
          AtmDispenseStatus.valueOf(payload.status().trim().toUpperCase());
      validated =
          DispenseConservation.parse(
              payload.requestedAmount(),
              payload.dispensedAmount(),
              payload.unfulfilledAmount(),
              payload.currency(),
              parsedStatus);
      if (validated.requestedAmount().compareTo(withdrawal.getRequestedAmount()) != 0
          || !validated.currency().equals(withdrawal.getCurrency())) {
        throw new IllegalArgumentException(
            "ATM dispense status requested amount/currency disagrees with original withdrawal");
      }
    } catch (Exception ex) {
      withdrawal.markConflictingOutcome(ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
      withdrawalRepository.save(withdrawal);
      transfer.updateResolutionStatus(PendingAction.QUERY_DISPENSE, true, clock.instant());
      transfer.recordStage(
          "query_dispense",
          StageOutcome.UNKNOWN,
          "[reasonCode=ATM_CONFLICTING_OUTCOME] Invalid ATM dispense payload: " + ex.getMessage(),
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    if (!validated.status().isAuthoritative()) {
      withdrawal.updateHardwareState(
          AtmDispenseStatus.DIAGNOSTICS_PENDING.name(), payload.reasonCode(), clock.instant());
      withdrawalRepository.save(withdrawal);
      transfer.updateResolutionStatus(PendingAction.QUERY_DISPENSE, false, clock.instant());
      transfer.recordStage(
          "query_dispense",
          StageOutcome.UNKNOWN,
          "ATM reported DIAGNOSTICS_PENDING; awaiting physical settlement",
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    // Conflicting outcome protection: if an authoritative outcome was already captured and differs,
    // halt!
    if (withdrawal.hasAuthoritativeOutcome() && isConflictingOutcome(withdrawal, validated)) {
      withdrawal.markConflictingOutcome(ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
      withdrawalRepository.save(withdrawal);
      transfer.updateResolutionStatus(PendingAction.QUERY_DISPENSE, true, clock.instant());
      transfer.recordStage(
          "query_dispense",
          StageOutcome.UNKNOWN,
          "[reasonCode=ATM_CONFLICTING_OUTCOME] Conflicting physical outcome reported by ATM "
              + atmInst.id(),
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    return handleConfirmedOutcome(transfer, withdrawal, fromInst, validated, payload.reasonCode());
  }

  /**
   * Processes an asynchronous/callback physical confirmation notice. Identical repeats are
   * idempotent no-ops; contradictory outcomes flag {@code conflictingEventDetected = true} and
   * reject with {@code ATM_CONFLICTING_OUTCOME} without triggering duplicate compensation.
   */
  public AtmWithdrawalEntity confirmDispense(
      Transfer transfer, AtmWithdrawalEntity withdrawal, AtmDispenseResponsePayload notice) {
    if (notice == null || notice.status() == null || notice.status().isBlank()) {
      throw new InvalidTransferRequestException("Dispense confirmation status is required.");
    }
    if (notice.terminalId() != null
        && !notice.terminalId().isBlank()
        && !notice.terminalId().equals(withdrawal.getTerminalId())) {
      withdrawal.markConflictingOutcome(ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
      withdrawalRepository.save(withdrawal);
      throw new ConflictingDispenseOutcomeException(
          "Confirmation terminalId '%s' does not match withdrawal terminal '%s'."
              .formatted(notice.terminalId(), withdrawal.getTerminalId()));
    }
    if (notice.transactionId() != null
        && !notice.transactionId().isBlank()
        && !notice.transactionId().equals(transfer.getId())) {
      throw new InvalidTransferRequestException(
          "Confirmation transactionId '%s' does not match path transactionId '%s'."
              .formatted(notice.transactionId(), transfer.getId()));
    }

    AtmDispenseStatus parsedStatus;
    try {
      parsedStatus = AtmDispenseStatus.valueOf(notice.status().trim().toUpperCase());
    } catch (IllegalArgumentException ex) {
      throw new InvalidTransferRequestException(
          "Unsupported ATM dispense status in confirmation: " + notice.status());
    }
    DispenseConservation validated;
    try {
      validated =
          DispenseConservation.parse(
              notice.requestedAmount(),
              notice.dispensedAmount(),
              notice.unfulfilledAmount(),
              notice.currency(),
              parsedStatus);
    } catch (IllegalArgumentException ex) {
      throw new InvalidTransferRequestException(ex.getMessage());
    }

    if (validated.requestedAmount().compareTo(withdrawal.getRequestedAmount()) != 0
        || !validated.currency().equals(withdrawal.getCurrency())) {
      withdrawal.markConflictingOutcome(ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
      withdrawalRepository.save(withdrawal);
      throw new ConflictingDispenseOutcomeException(
          "Confirmation requested amount/currency disagrees with original withdrawal.");
    }

    if (!validated.status().isAuthoritative()) {
      if (withdrawal.hasAuthoritativeOutcome()) {
        withdrawal.markConflictingOutcome(
            ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
        withdrawalRepository.save(withdrawal);
        throw new ConflictingDispenseOutcomeException(
            "Received DIAGNOSTICS_PENDING after authoritative outcome was already recorded.");
      }
      return withdrawal;
    }

    if (withdrawal.hasAuthoritativeOutcome()) {
      if (isConflictingOutcome(withdrawal, validated)) {
        withdrawal.markConflictingOutcome(
            ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
        withdrawalRepository.save(withdrawal);
        if (transfer.getState() == TransferState.UNKNOWN) {
          transfer.updateResolutionStatus(transfer.getPendingAction(), true, clock.instant());
        }
        if (traceRecorder != null) {
          traceRecorder.recordStage(transfer.getId(), "DISPENSE_OUTCOME_CONFLICT", clock.instant());
        }
        transfer.recordStage(
            "DISPENSE_OUTCOME_CONFLICT",
            StageOutcome.FAILED,
            "[reasonCode=ATM_CONFLICTING_OUTCOME] Rejected conflicting confirmation (%s dispensed=%s)"
                .formatted(validated.status().name(), validated.dispensedAmount().toPlainString()),
            clock.instant());
        persistTransfer(transfer);
        throw new ConflictingDispenseOutcomeException(
            "Conflicting physical dispense outcome reported for withdrawal "
                + transfer.getId()
                + "; manual review required.");
      }
      // Identical duplicate DISPENSE_STATUS_CONFIRMED notice -> idempotent no-op
      return withdrawal;
    }

    if (transfer.getState() != TransferState.UNKNOWN) {
      return withdrawal;
    }
    if (transfer.getPendingAction() != PendingAction.QUERY_DISPENSE) {
      // Out-of-order notice before debit confirmation and an outstanding dispense request:
      // keep diagnostic trace without compensating, moving cash, or terminating the withdrawal.
      if (traceRecorder != null) {
        traceRecorder.recordStage(
            transfer.getId(), "DISPENSE_CONFIRMATION_OUT_OF_ORDER", clock.instant());
      }
      transfer.recordStage(
          "DISPENSE_CONFIRMATION_OUT_OF_ORDER",
          StageOutcome.UNKNOWN,
          "Ignored out-of-order confirmation (%s dispensed=%s) while pendingAction=%s (debit/dispense not yet confirmed)"
              .formatted(
                  validated.status().name(),
                  validated.dispensedAmount().toPlainString(),
                  transfer.getPendingAction().name()),
          clock.instant());
      persistTransfer(transfer);
      return withdrawal;
    }
    Institution fromInst = registry.institution(transfer.getFrom().institutionId());
    handleConfirmedOutcome(transfer, withdrawal, fromInst, validated, notice.reasonCode());
    return withdrawalRepository.findById(transfer.getId()).orElse(withdrawal);
  }

  private Transfer applyAtmDispenseOutcome(
      Transfer transfer,
      AtmWithdrawalEntity withdrawal,
      Institution fromInst,
      AtmCallOutcome outcome) {
    return switch (outcome.status()) {
      case TIMED_OUT -> {
        withdrawal.updateHardwareState("UNKNOWN", null, clock.instant());
        withdrawalRepository.save(withdrawal);
        transfer.markUnknown(
            "atm_dispense",
            PendingAction.QUERY_DISPENSE,
            false,
            outcome.errorMessage(),
            clock.instant());
        recordStateChange(
            transfer.getId(), "atm_dispense", TransferState.IN_PROGRESS, TransferState.UNKNOWN);
        persistTransfer(transfer);
        yield transfer;
      }
      case DIAGNOSTICS_PENDING -> {
        String reason =
            outcome.response() != null ? outcome.response().reasonCode() : outcome.reasonCode();
        withdrawal.updateHardwareState(
            AtmDispenseStatus.DIAGNOSTICS_PENDING.name(), reason, clock.instant());
        withdrawalRepository.save(withdrawal);
        transfer.markUnknown(
            "atm_dispense",
            PendingAction.QUERY_DISPENSE,
            false,
            "ATM returned DIAGNOSTICS_PENDING; awaiting STATUS_QUERY confirmation",
            clock.instant());
        recordStateChange(
            transfer.getId(), "atm_dispense", TransferState.IN_PROGRESS, TransferState.UNKNOWN);
        persistTransfer(transfer);
        yield transfer;
      }
      case INVALID_PAYLOAD -> {
        withdrawal.markConflictingOutcome(
            ReasonCode.ATM_CONFLICTING_OUTCOME.code(), clock.instant());
        withdrawalRepository.save(withdrawal);
        transfer.markUnknown(
            "atm_dispense",
            PendingAction.QUERY_DISPENSE,
            true,
            "[reasonCode=ATM_CONFLICTING_OUTCOME] " + outcome.errorMessage(),
            clock.instant());
        recordStateChange(
            transfer.getId(), "atm_dispense", TransferState.IN_PROGRESS, TransferState.UNKNOWN);
        persistTransfer(transfer);
        yield transfer;
      }
      case REJECTED -> {
        // Explicit 4xx hardware/cassette rejection before dispense -> full compensation
        String reason =
            outcome.reasonCode() != null && !outcome.reasonCode().isBlank()
                ? outcome.reasonCode()
                : ReasonCode.ATM_HARDWARE_FAULT.code();
        BigDecimal requested = withdrawal.getRequestedAmount();
        withdrawal.recordOutcome(
            AtmDispenseStatus.NOT_DISPENSED.name(),
            BigDecimal.ZERO,
            requested,
            reason,
            clock.instant());
        withdrawalRepository.save(withdrawal);
        yield dispatchCompensationCredit(transfer, withdrawal, fromInst, requested, false, reason);
      }
      case COMPLETED -> {
        AtmDispenseResponsePayload body = outcome.response();
        DispenseConservation validated =
            DispenseConservation.parse(
                body.requestedAmount(),
                body.dispensedAmount(),
                body.unfulfilledAmount(),
                body.currency(),
                AtmDispenseStatus.valueOf(body.status().trim().toUpperCase()));
        yield handleConfirmedOutcome(transfer, withdrawal, fromInst, validated, body.reasonCode());
      }
    };
  }

  private Transfer handleConfirmedOutcome(
      Transfer transfer,
      AtmWithdrawalEntity withdrawal,
      Institution fromInst,
      DispenseConservation validated,
      String rawReasonCode) {
    withdrawal.recordOutcome(
        validated.status().name(),
        validated.dispensedAmount(),
        validated.unfulfilledAmount(),
        rawReasonCode,
        clock.instant());
    withdrawalRepository.save(withdrawal);

    if (validated.dispensedAmount().signum() > 0) {
      recordAtmLedgerLeg(
          transfer,
          "dispense",
          JournalEntryType.STANDARD,
          LedgerService.ATM_CLEARING,
          transfer.getTo(),
          validated.dispensedAmount(),
          "ATM physical cash dispense confirmed at " + withdrawal.getTerminalId());
    }

    if (traceRecorder != null) {
      traceRecorder.recordStage(transfer.getId(), "DISPENSE_STATUS_CONFIRMED", clock.instant());
    }
    transfer.recordStage(
        "DISPENSE_STATUS_CONFIRMED",
        validated.dispensedAmount().signum() > 0 ? StageOutcome.PASSED : StageOutcome.FAILED,
        "ATM confirmed %s (dispensed=%s, unfulfilled=%s)"
            .formatted(
                validated.status().name(),
                validated.dispensedAmount().toPlainString(),
                validated.unfulfilledAmount().toPlainString()),
        clock.instant());

    if (validated.status() == AtmDispenseStatus.DISPENSED) {
      TransferState prev = transfer.getState();
      transfer.complete("atm_dispense", clock.instant());
      recordStateChange(transfer.getId(), "atm_dispense", prev, TransferState.COMPLETED);
      persistTransfer(transfer);
      return transfer;
    }

    boolean completeOnCompensation = validated.status() == AtmDispenseStatus.PARTIALLY_DISPENSED;
    String effectiveReason =
        rawReasonCode != null && !rawReasonCode.isBlank() ? rawReasonCode : ReasonCode.MS03.code();
    return dispatchCompensationCredit(
        transfer,
        withdrawal,
        fromInst,
        validated.unfulfilledAmount(),
        completeOnCompensation,
        effectiveReason);
  }

  private Transfer dispatchCompensationCredit(
      Transfer transfer,
      AtmWithdrawalEntity withdrawal,
      Institution fromInst,
      BigDecimal unfulfilledAmount,
      boolean completeWhenCredited,
      String failureReasonCode) {
    if (traceRecorder != null) {
      traceRecorder.recordStage(transfer.getId(), "compensate_unfulfilled", clock.instant());
    }
    LegRequestPayload creditPayload =
        new LegRequestPayload(
            withdrawal.getAdjustmentTransactionId(),
            "CREDIT",
            transfer.getFrom().accountReference(),
            new MoneyPayload(unfulfilledAmount.toPlainString(), withdrawal.getCurrency()),
            transfer.getReference(),
            null,
            "SYNTHETIC");

    PaymentCallOutcome creditOutcome =
        sendPaymentLeg(
            transfer.getId(),
            "compensate_unfulfilled",
            fromInst.id(),
            fromInst.baseUrl(),
            withdrawal.getAdjustmentIdempotencyKey(),
            creditPayload);

    return handleCompensationOutcome(
        transfer, withdrawal, creditOutcome, completeWhenCredited, failureReasonCode);
  }

  private Transfer resolvePendingCompensation(
      Transfer transfer, AtmWithdrawalEntity withdrawal, Institution fromInst) {
    if (traceRecorder != null) {
      traceRecorder.recordStage(transfer.getId(), "compensate_unfulfilled", clock.instant());
    }
    Optional<LegResponsePayload> creditOpt =
        queryPaymentLegSafe(
            transfer.getId(),
            "compensate_unfulfilled",
            fromInst,
            withdrawal.getAdjustmentTransactionId(),
            "CREDIT");
    if (creditOpt == null) {
      transfer.recordStage(
          "compensate_unfulfilled",
          StageOutcome.UNKNOWN,
          "Status query for compensating credit failed; remains UNKNOWN",
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    boolean completeWhenCredited =
        withdrawal.getDispensedAmount() != null && withdrawal.getDispensedAmount().signum() > 0;
    String failureReason =
        withdrawal.getReasonCode() != null && !withdrawal.getReasonCode().isBlank()
            ? withdrawal.getReasonCode()
            : ReasonCode.MS03.code();

    if (creditOpt.isPresent()) {
      String status = creditOpt.get().status();
      if ("COMPLETED".equalsIgnoreCase(status)) {
        return handleCompensationOutcome(
            transfer,
            withdrawal,
            PaymentCallOutcome.completed(creditOpt.get().participantReference()),
            completeWhenCredited,
            failureReason);
      }
      if ("REJECTED".equalsIgnoreCase(status)) {
        return handleCompensationOutcome(
            transfer,
            withdrawal,
            PaymentCallOutcome.rejected(
                creditOpt.get().reasonCode(), "Issuing bank rejected compensating credit"),
            completeWhenCredited,
            failureReason);
      }
      transfer.recordStage(
          "compensate_unfulfilled",
          StageOutcome.UNKNOWN,
          "Issuing bank reported non-terminal compensation status: " + status,
          clock.instant());
      persistTransfer(transfer);
      return transfer;
    }

    // 404 on adjustment credit -> resend with exact same adjustmentIdempotencyKey
    return dispatchCompensationCredit(
        transfer,
        withdrawal,
        fromInst,
        withdrawal.getUnfulfilledAmount(),
        completeWhenCredited,
        failureReason);
  }

  private Transfer handleCompensationOutcome(
      Transfer transfer,
      AtmWithdrawalEntity withdrawal,
      PaymentCallOutcome outcome,
      boolean completeWhenCredited,
      String failureReasonCode) {
    TransferState prev = transfer.getState();
    switch (outcome.status()) {
      case COMPLETED -> {
        recordAtmLedgerLeg(
            transfer,
            "adjustment",
            JournalEntryType.ADJUSTMENT,
            LedgerService.ATM_CLEARING,
            transfer.getFrom(),
            withdrawal.getUnfulfilledAmount(),
            "ATM unfulfilled amount compensating credit");
        if (traceRecorder != null) {
          traceRecorder.recordStage(
              transfer.getId(), "COMPENSATING_CREDIT_POSTED", clock.instant());
        }
        transfer.recordStage(
            "COMPENSATING_CREDIT_POSTED",
            StageOutcome.PASSED,
            "Posted compensating credit %s %s"
                .formatted(
                    withdrawal.getUnfulfilledAmount().toPlainString(), withdrawal.getCurrency()),
            clock.instant());
        if (completeWhenCredited) {
          transfer.complete("compensate_unfulfilled", clock.instant());
          recordStateChange(
              transfer.getId(), "compensate_unfulfilled", prev, TransferState.COMPLETED);
        } else {
          transfer.reject(
              "compensate_unfulfilled",
              failureReasonCode,
              Emitter.DESTINATION,
              "Full compensating credit posted after NOT_DISPENSED",
              clock.instant());
          recordStateChange(
              transfer.getId(), "compensate_unfulfilled", prev, TransferState.REJECTED);
        }
        persistTransfer(transfer);
        return transfer;
      }
      case TIMED_OUT -> {
        if (prev == TransferState.UNKNOWN) {
          transfer.updateResolutionStatus(
              PendingAction.COMPENSATE_UNFULFILLED, false, clock.instant());
          transfer.recordStage(
              "compensate_unfulfilled",
              StageOutcome.UNKNOWN,
              "Compensating credit timed out: " + outcome.errorMessage(),
              clock.instant());
        } else {
          transfer.markUnknown(
              "compensate_unfulfilled",
              PendingAction.COMPENSATE_UNFULFILLED,
              false,
              "Compensating credit timed out: " + outcome.errorMessage(),
              clock.instant());
          recordStateChange(
              transfer.getId(), "compensate_unfulfilled", prev, TransferState.UNKNOWN);
        }
        persistTransfer(transfer);
        return transfer;
      }
      case REJECTED -> {
        String rejectReason =
            outcome.reasonCode() != null && !outcome.reasonCode().isBlank()
                ? outcome.reasonCode()
                : "AC04";
        withdrawal.updateHardwareState(
            withdrawal.getHardwareState(), rejectReason, clock.instant());
        withdrawalRepository.save(withdrawal);
        String msg =
            "[reasonCode="
                + rejectReason
                + "] Issuing bank rejected compensating credit ("
                + outcome.errorMessage()
                + ")";
        if (prev == TransferState.UNKNOWN) {
          transfer.updateResolutionStatus(
              PendingAction.COMPENSATE_UNFULFILLED, true, clock.instant());
          transfer.recordStage("compensate_unfulfilled", StageOutcome.FAILED, msg, clock.instant());
        } else {
          transfer.markUnknown(
              "compensate_unfulfilled",
              PendingAction.COMPENSATE_UNFULFILLED,
              true,
              msg,
              clock.instant());
          recordStateChange(
              transfer.getId(), "compensate_unfulfilled", prev, TransferState.UNKNOWN);
        }
        persistTransfer(transfer);
        return transfer;
      }
    }
    return transfer;
  }

  private boolean isConflictingOutcome(
      AtmWithdrawalEntity existing, DispenseConservation incoming) {
    if (!existing.getHardwareState().equals(incoming.status().name())) {
      return true;
    }
    if (existing.getDispensedAmount() != null
        && existing.getDispensedAmount().compareTo(incoming.dispensedAmount()) != 0) {
      return true;
    }
    return existing.getUnfulfilledAmount() != null
        && existing.getUnfulfilledAmount().compareTo(incoming.unfulfilledAmount()) != 0;
  }

  private Optional<LegResponsePayload> queryPaymentLegSafe(
      String transferId, String stage, Institution inst, String legTxId, String direction) {
    long start = System.currentTimeMillis();
    Instant callAt = clock.instant();
    try {
      Optional<LegResponsePayload> result =
          participantClient.queryLegStatus(inst.baseUrl(), legTxId, direction);
      if (traceRecorder != null) {
        traceRecorder.recordOutboundCall(
            transferId,
            stage,
            inst.id(),
            Map.of("transactionId", legTxId, "leg", direction),
            result.orElse(null),
            System.currentTimeMillis() - start,
            callAt);
      }
      return result;
    } catch (Exception ex) {
      if (traceRecorder != null) {
        traceRecorder.recordOutboundCall(
            transferId,
            stage,
            inst.id(),
            Map.of("transactionId", legTxId, "leg", direction),
            Map.of("error", String.valueOf(ex.getMessage())),
            System.currentTimeMillis() - start,
            callAt);
      }
      return null;
    }
  }

  private Optional<AtmDispenseResponsePayload> queryAtmStatusWithFault(
      String transactionId, Institution atmInst) {
    long start = System.currentTimeMillis();
    Instant callAt = clock.instant();
    if (faultService != null) {
      FaultDecision decision = faultService.evaluateOutboundCall(atmInst.id(), "query_dispense");
      if (decision.triggered()) {
        recordFaultInjected(transactionId, "query_dispense", atmInst.id(), decision);
        if (decision.faultType() == FaultType.TIMEOUT) {
          if (decision.behavior() == FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING) {
            try {
              participantClient.queryAtmDispenseStatus(atmInst.baseUrl(), transactionId);
            } catch (RuntimeException ex) {
              log.debug("RESPONSE_LOST_AFTER_PROCESSING query error: {}", ex.getMessage());
            }
          }
          if (traceRecorder != null) {
            traceRecorder.recordOutboundCall(
                transactionId,
                "query_dispense",
                atmInst.id(),
                Map.of("transactionId", transactionId),
                Map.of("error", "TIMED_OUT"),
                System.currentTimeMillis() - start,
                callAt);
          }
          throw new IllegalStateException("Simulated timeout querying ATM status");
        } else if (decision.faultType() == FaultType.DELAY && decision.delayMs() > 0) {
          sleepQuietly(decision.delayMs());
        } else if (decision.faultType() == FaultType.DUPLICATE_DELIVERY) {
          long firstStart = System.currentTimeMillis();
          Instant firstCallAt = clock.instant();
          Optional<AtmDispenseResponsePayload> firstResult;
          try {
            firstResult =
                participantClient.queryAtmDispenseStatus(atmInst.baseUrl(), transactionId);
          } catch (RuntimeException ex) {
            if (traceRecorder != null) {
              traceRecorder.recordOutboundCall(
                  transactionId,
                  "query_dispense",
                  atmInst.id(),
                  Map.of("transactionId", transactionId),
                  Map.of("error", String.valueOf(ex.getMessage())),
                  System.currentTimeMillis() - firstStart,
                  firstCallAt);
            }
            throw ex;
          }
          if (traceRecorder != null) {
            traceRecorder.recordOutboundCall(
                transactionId,
                "query_dispense",
                atmInst.id(),
                Map.of("transactionId", transactionId),
                firstResult.orElse(null),
                System.currentTimeMillis() - firstStart,
                firstCallAt);
          }
          start = System.currentTimeMillis();
          callAt = clock.instant();
        }
      }
    }
    Optional<AtmDispenseResponsePayload> result;
    try {
      result = participantClient.queryAtmDispenseStatus(atmInst.baseUrl(), transactionId);
    } catch (RuntimeException ex) {
      if (traceRecorder != null) {
        traceRecorder.recordOutboundCall(
            transactionId,
            "query_dispense",
            atmInst.id(),
            Map.of("transactionId", transactionId),
            Map.of("error", String.valueOf(ex.getMessage())),
            System.currentTimeMillis() - start,
            callAt);
      }
      throw ex;
    }
    if (traceRecorder != null) {
      traceRecorder.recordOutboundCall(
          transactionId,
          "query_dispense",
          atmInst.id(),
          Map.of("transactionId", transactionId),
          result.orElse(null),
          System.currentTimeMillis() - start,
          callAt);
    }
    return result;
  }

  private PaymentCallOutcome sendPaymentLeg(
      String transactionId,
      String stage,
      String targetInstitutionId,
      String baseUrl,
      String idempotencyKey,
      LegRequestPayload payload) {
    long start = System.currentTimeMillis();
    Instant callAt = clock.instant();

    if (faultService != null) {
      FaultDecision decision = faultService.evaluateOutboundCall(targetInstitutionId, stage);
      if (decision.triggered()) {
        recordFaultInjected(transactionId, stage, targetInstitutionId, decision);
        if (decision.faultType() == FaultType.TIMEOUT) {
          if (decision.behavior() == FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING) {
            try {
              participantClient.applyLeg(baseUrl, idempotencyKey, payload);
            } catch (RuntimeException ex) {
              log.warn(
                  "RESPONSE_LOST_AFTER_PROCESSING payment delivery error tx={} stage={}: {}",
                  transactionId,
                  stage,
                  ex.getMessage());
            }
          }
          PaymentCallOutcome outcome =
              PaymentCallOutcome.timedOut(
                  "Simulated timeout via fault injection on target " + targetInstitutionId);
          if (traceRecorder != null) {
            traceRecorder.recordOutboundCall(
                transactionId,
                stage,
                targetInstitutionId,
                payload,
                outcome,
                System.currentTimeMillis() - start,
                callAt);
          }
          return outcome;
        } else if (decision.faultType() == FaultType.DELAY && decision.delayMs() > 0) {
          sleepQuietly(decision.delayMs());
        } else if (decision.faultType() == FaultType.DUPLICATE_DELIVERY) {
          participantClient.applyLeg(baseUrl, idempotencyKey, payload);
        }
      }
    }

    PaymentCallOutcome outcome = participantClient.applyLeg(baseUrl, idempotencyKey, payload);
    if (traceRecorder != null) {
      traceRecorder.recordOutboundCall(
          transactionId,
          stage,
          targetInstitutionId,
          payload,
          outcome,
          System.currentTimeMillis() - start,
          callAt);
    }
    return outcome;
  }

  private AtmCallOutcome sendAtmDispense(
      String transactionId,
      String stage,
      String atmId,
      String baseUrl,
      String idempotencyKey,
      AtmDispenseRequestPayload payload) {
    long start = System.currentTimeMillis();
    Instant callAt = clock.instant();

    if (faultService != null) {
      FaultDecision decision = faultService.evaluateOutboundCall(atmId, stage);
      if (decision.triggered()) {
        recordFaultInjected(transactionId, stage, atmId, decision);
        if (decision.faultType() == FaultType.TIMEOUT) {
          if (decision.behavior() == FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING) {
            try {
              participantClient.dispenseCash(baseUrl, idempotencyKey, payload);
            } catch (RuntimeException ex) {
              log.warn(
                  "RESPONSE_LOST_AFTER_PROCESSING dispense delivery error tx={}: {}",
                  transactionId,
                  ex.getMessage());
            }
          }
          AtmCallOutcome outcome =
              AtmCallOutcome.timedOut("Simulated timeout via fault injection on ATM " + atmId);
          if (traceRecorder != null) {
            traceRecorder.recordOutboundCall(
                transactionId,
                stage,
                atmId,
                payload,
                outcome,
                System.currentTimeMillis() - start,
                callAt);
          }
          return outcome;
        } else if (decision.faultType() == FaultType.DELAY && decision.delayMs() > 0) {
          sleepQuietly(decision.delayMs());
        } else if (decision.faultType() == FaultType.DUPLICATE_DELIVERY) {
          participantClient.dispenseCash(baseUrl, idempotencyKey, payload);
        }
      }
    }

    AtmCallOutcome outcome = participantClient.dispenseCash(baseUrl, idempotencyKey, payload);
    if (traceRecorder != null) {
      traceRecorder.recordOutboundCall(
          transactionId,
          stage,
          atmId,
          payload,
          outcome,
          System.currentTimeMillis() - start,
          callAt);
    }
    return outcome;
  }

  private void recordFaultInjected(
      String transactionId, String stage, String target, FaultDecision decision) {
    if (traceRecorder == null) {
      return;
    }
    String faultId =
        decision.matchedRule() != null
            ? decision.matchedRule().faultId()
            : decision.faultType().name();
    traceRecorder.recordFaultInjected(transactionId, stage, target, faultId, clock.instant());
  }

  private void recordStateChange(
      String transactionId, String stage, TransferState fromState, TransferState toState) {
    if (traceRecorder != null) {
      traceRecorder.recordStateChange(transactionId, stage, fromState, toState, clock.instant());
    }
  }

  private Transfer createAndReject(
      String transactionId,
      String networkId,
      String idempotencyKey,
      AccountRef from,
      AccountRef to,
      Money money,
      String reference,
      String reasonCode,
      Emitter emitter,
      String details) {
    Instant now = clock.instant();
    Transfer transfer =
        Transfer.create(transactionId, networkId, idempotencyKey, from, to, money, reference, now);
    transfer.reject("validate_routing", reasonCode, emitter, details, now);
    persistTransfer(transfer);

    AtmWithdrawalEntity withdrawal =
        AtmWithdrawalEntity.initiate(
            SimulationRunContext.resolveRunId(runContext),
            transactionId,
            to.institutionId(),
            money.amount(),
            money.currency(),
            now);
    withdrawal.updateHardwareState("NOT_ATTEMPTED", reasonCode, now);
    withdrawalRepository.save(withdrawal);

    if (traceRecorder != null) {
      traceRecorder.recordStage(transactionId, "WITHDRAWAL_REQUESTED", now);
      traceRecorder.recordStateChange(transactionId, "created", null, TransferState.CREATED, now);
      traceRecorder.recordStage(transactionId, "validate_routing", now);
      traceRecorder.recordStateChange(
          transactionId, "validate_routing", TransferState.CREATED, TransferState.REJECTED, now);
    }
    return transfer;
  }

  private void persistTransfer(Transfer transfer) {
    persistenceHelper.persistTransfer(transfer);
  }

  private void recordAtmLedgerLeg(
      Transfer transfer,
      String suffix,
      JournalEntryType entryType,
      AccountRef debitAccount,
      AccountRef creditAccount,
      BigDecimal amount,
      String description) {
    if (ledgerService == null || amount == null || amount.signum() <= 0) {
      return;
    }
    ledgerService.postEntry(
        new PostJournalCommand(
            SimulationRunContext.resolveRunId(runContext),
            transfer.getId(),
            transfer.getId() + ":" + suffix,
            entryType,
            null,
            null,
            null,
            description,
            List.of(
                new PostingLine(
                    debitAccount,
                    PostingDirection.DEBIT,
                    new Money(amount, transfer.getMoney().currency())),
                new PostingLine(
                    creditAccount,
                    PostingDirection.CREDIT,
                    new Money(amount, transfer.getMoney().currency())))));
  }

  private static void sleepQuietly(long delayMs) {
    try {
      Thread.sleep(delayMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
