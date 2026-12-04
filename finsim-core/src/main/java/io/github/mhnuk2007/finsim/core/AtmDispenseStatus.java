package io.github.mhnuk2007.finsim.core;

/**
 * Physical cash dispensing states returned by an ATM participant or stored on an ATM withdrawal.
 *
 * <p>Per ADR 0002, ATM participants never emit {@code TransferState.UNKNOWN}; when hardware
 * reconciliation is still unsettled, the participant returns {@link #DIAGNOSTICS_PENDING}, which
 * FinSim maps to {@code TransferState.UNKNOWN} ({@link PendingAction#QUERY_DISPENSE}).
 */
public enum AtmDispenseStatus {
  DISPENSED,
  PARTIALLY_DISPENSED,
  NOT_DISPENSED,
  DIAGNOSTICS_PENDING;

  /** Returns {@code true} when a final physical delivery amount has been confirmed. */
  public boolean isAuthoritative() {
    return this != DIAGNOSTICS_PENDING;
  }
}
