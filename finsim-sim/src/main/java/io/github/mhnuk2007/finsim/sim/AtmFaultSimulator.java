package io.github.mhnuk2007.finsim.sim;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deterministic ATM hardware and network failure scenarios specified in Issue #33 / ADR 0002.
 *
 * <p>All monetary arithmetic uses {@link BigDecimal} and enforces {@code requested == dispensed +
 * unfulfilled}. Duplicate {@code transactionId} commands never decrement the cassette inventory
 * twice.
 */
public final class AtmFaultSimulator {

  public enum Scenario {
    FULL_DISPENSE,
    PARTIAL_JAM,
    PRE_DISPENSE_FAILURE,
    POWER_LOSS_AFTER_PARTIAL,
    TIMEOUT_AFTER_FULL_DISPENSE,
    LOST_ACK_AFTER_DISPENSE,
    DUPLICATE_DISPENSE_CONFIRMATION,
    DELAYED_STATUS_NOTIFICATION,
    CASSETTE_DEPLETION
  }

  public record SimulatedDispenseOutcome(
      String transactionId,
      String status,
      BigDecimal requestedAmount,
      BigDecimal dispensedAmount,
      BigDecimal unfulfilledAmount,
      String reasonCode,
      boolean transportTimeoutSimulated,
      long simulatedDelayMs,
      boolean duplicateDelivery,
      int diagnosticsPendingPollsRemaining) {

    public SimulatedDispenseOutcome {
      Objects.requireNonNull(transactionId, "transactionId");
      Objects.requireNonNull(status, "status");
      Objects.requireNonNull(requestedAmount, "requestedAmount");
      Objects.requireNonNull(dispensedAmount, "dispensedAmount");
      Objects.requireNonNull(unfulfilledAmount, "unfulfilledAmount");
      if (requestedAmount.compareTo(dispensedAmount.add(unfulfilledAmount)) != 0) {
        throw new IllegalStateException("Conservation violated inside AtmFaultSimulator");
      }
    }
  }

  private final AtmCassetteInventory inventory;
  private final DeterministicRandom random;
  private final Map<String, SimulatedDispenseOutcome> recordedOutcomes = new ConcurrentHashMap<>();

  public AtmFaultSimulator(AtmCassetteInventory inventory, long seed) {
    this.inventory = Objects.requireNonNull(inventory, "inventory");
    this.random = new DeterministicRandom(seed);
  }

  public AtmCassetteInventory inventory() {
    return inventory;
  }

  /**
   * Executes one deterministic dispense command against the physical cassette inventory. Repeated
   * calls with the same {@code transactionId} return the original outcome without touching cassette
   * note counts a second time.
   */
  public synchronized SimulatedDispenseOutcome executeDispense(
      String transactionId,
      BigDecimal requestedAmount,
      Scenario scenario,
      BigDecimal explicitPartialAmount,
      long delayMs) {
    Objects.requireNonNull(transactionId, "transactionId");
    Objects.requireNonNull(requestedAmount, "requestedAmount");
    Objects.requireNonNull(scenario, "scenario");

    SimulatedDispenseOutcome existing = recordedOutcomes.get(transactionId);
    if (existing != null) {
      return existing;
    }

    SimulatedDispenseOutcome computed =
        switch (scenario) {
          case FULL_DISPENSE -> dispenseFull(transactionId, requestedAmount, false, 0L, false);
          case TIMEOUT_AFTER_FULL_DISPENSE ->
              dispenseFull(transactionId, requestedAmount, true, 0L, false);
          case LOST_ACK_AFTER_DISPENSE ->
              dispenseFull(transactionId, requestedAmount, true, 0L, false);
          case DUPLICATE_DISPENSE_CONFIRMATION ->
              dispenseFull(transactionId, requestedAmount, false, 0L, true);
          case DELAYED_STATUS_NOTIFICATION ->
              dispenseFull(transactionId, requestedAmount, false, Math.max(delayMs, 50L), false);
          case PRE_DISPENSE_FAILURE ->
              new SimulatedDispenseOutcome(
                  transactionId,
                  "NOT_DISPENSED",
                  requestedAmount,
                  BigDecimal.ZERO,
                  requestedAmount,
                  "ATM_HARDWARE_FAULT",
                  false,
                  0L,
                  false,
                  0);
          case CASSETTE_DEPLETION ->
              new SimulatedDispenseOutcome(
                  transactionId,
                  "NOT_DISPENSED",
                  requestedAmount,
                  BigDecimal.ZERO,
                  requestedAmount,
                  "ATM_CASSETTE_DEPLETED",
                  false,
                  0L,
                  false,
                  0);
          case PARTIAL_JAM ->
              dispensePartial(transactionId, requestedAmount, explicitPartialAmount, 0);
          case POWER_LOSS_AFTER_PARTIAL ->
              dispensePartial(transactionId, requestedAmount, explicitPartialAmount, 1);
        };

    recordedOutcomes.put(transactionId, computed);
    return computed;
  }

  /** Polls authoritative physical status during {@code STATUS_QUERY} / `/resolve`. */
  public synchronized Optional<SimulatedDispenseOutcome> queryStatus(String transactionId) {
    SimulatedDispenseOutcome current = recordedOutcomes.get(transactionId);
    if (current == null) {
      return Optional.empty();
    }
    if (current.diagnosticsPendingPollsRemaining() > 0) {
      SimulatedDispenseOutcome updated =
          new SimulatedDispenseOutcome(
              current.transactionId(),
              current.diagnosticsPendingPollsRemaining() - 1 == 0
                  ? (current.dispensedAmount().signum() > 0
                      ? (current.unfulfilledAmount().signum() == 0
                          ? "DISPENSED"
                          : "PARTIALLY_DISPENSED")
                      : "NOT_DISPENSED")
                  : "DIAGNOSTICS_PENDING",
              current.requestedAmount(),
              current.dispensedAmount(),
              current.unfulfilledAmount(),
              current.reasonCode(),
              false,
              current.simulatedDelayMs(),
              current.duplicateDelivery(),
              current.diagnosticsPendingPollsRemaining() - 1);
      recordedOutcomes.put(transactionId, updated);
      return Optional.of(
          new SimulatedDispenseOutcome(
              current.transactionId(),
              "DIAGNOSTICS_PENDING",
              current.requestedAmount(),
              current.dispensedAmount(),
              current.unfulfilledAmount(),
              current.reasonCode(),
              false,
              current.simulatedDelayMs(),
              current.duplicateDelivery(),
              current.diagnosticsPendingPollsRemaining() - 1));
    }
    String resolvedStatus =
        current.dispensedAmount().compareTo(current.requestedAmount()) == 0
            ? "DISPENSED"
            : current.dispensedAmount().signum() > 0 ? "PARTIALLY_DISPENSED" : "NOT_DISPENSED";
    SimulatedDispenseOutcome settled =
        new SimulatedDispenseOutcome(
            current.transactionId(),
            resolvedStatus,
            current.requestedAmount(),
            current.dispensedAmount(),
            current.unfulfilledAmount(),
            current.reasonCode(),
            false,
            current.simulatedDelayMs(),
            current.duplicateDelivery(),
            0);
    recordedOutcomes.put(transactionId, settled);
    return Optional.of(settled);
  }

  private SimulatedDispenseOutcome dispenseFull(
      String transactionId,
      BigDecimal requestedAmount,
      boolean transportTimeoutSimulated,
      long delayMs,
      boolean duplicateDelivery) {
    Optional<Map<BigDecimal, Integer>> allocation = inventory.planDispense(requestedAmount);
    if (allocation.isEmpty()) {
      return new SimulatedDispenseOutcome(
          transactionId,
          "NOT_DISPENSED",
          requestedAmount,
          BigDecimal.ZERO,
          requestedAmount,
          "ATM_CASSETTE_DEPLETED",
          false,
          0L,
          false,
          0);
    }
    BigDecimal dispensed = inventory.commitNotes(allocation.get());
    BigDecimal unfulfilled = requestedAmount.subtract(dispensed);
    return new SimulatedDispenseOutcome(
        transactionId,
        "DISPENSED",
        requestedAmount,
        dispensed,
        unfulfilled,
        null,
        transportTimeoutSimulated,
        delayMs,
        duplicateDelivery,
        0);
  }

  private SimulatedDispenseOutcome dispensePartial(
      String transactionId,
      BigDecimal requestedAmount,
      BigDecimal explicitPartialAmount,
      int pendingPolls) {
    Optional<Map<BigDecimal, Integer>> allocation;
    if (explicitPartialAmount != null) {
      if (explicitPartialAmount.signum() <= 0
          || explicitPartialAmount.compareTo(requestedAmount) >= 0) {
        throw new IllegalArgumentException(
            "explicitPartialAmount must satisfy 0 < partial < requested");
      }
      allocation = inventory.planDispense(explicitPartialAmount);
    } else {
      allocation = inventory.planDeterministicPartialJam(requestedAmount, random);
    }

    if (allocation.isEmpty()) {
      return new SimulatedDispenseOutcome(
          transactionId,
          pendingPolls > 0 ? "DIAGNOSTICS_PENDING" : "NOT_DISPENSED",
          requestedAmount,
          BigDecimal.ZERO,
          requestedAmount,
          "ATM_CASSETTE_DEPLETED",
          false,
          0L,
          false,
          pendingPolls);
    }
    BigDecimal dispensed = inventory.commitNotes(allocation.get());
    BigDecimal unfulfilled = requestedAmount.subtract(dispensed);
    return new SimulatedDispenseOutcome(
        transactionId,
        pendingPolls > 0 ? "DIAGNOSTICS_PENDING" : "PARTIALLY_DISPENSED",
        requestedAmount,
        dispensed,
        unfulfilled,
        "ATM_HARDWARE_FAULT",
        false,
        0L,
        false,
        pendingPolls);
  }
}
