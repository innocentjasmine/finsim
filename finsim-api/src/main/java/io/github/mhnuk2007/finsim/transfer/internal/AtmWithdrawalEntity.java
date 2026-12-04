package io.github.mhnuk2007.finsim.transfer.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Companion 1:1 persistence entity for ATM withdrawals backed by a {@link TransferEntity} (ADR
 * 0002).
 */
@Entity
@Table(name = "atm_withdrawals")
public class AtmWithdrawalEntity {

  @Id
  @Column(name = "transfer_id", length = 64)
  private String transferId;

  @Column(name = "terminal_id", nullable = false, length = 64)
  private String terminalId;

  @Column(name = "requested_amount", nullable = false, precision = 22, scale = 8)
  private BigDecimal requestedAmount;

  @Column(name = "dispensed_amount", precision = 22, scale = 8)
  private BigDecimal dispensedAmount;

  @Column(name = "unfulfilled_amount", precision = 22, scale = 8)
  private BigDecimal unfulfilledAmount;

  @Column(name = "currency", nullable = false, length = 3)
  private String currency;

  @Column(name = "hardware_state", nullable = false, length = 32)
  private String hardwareState;

  @Column(name = "reason_code", length = 32)
  private String reasonCode;

  @Column(name = "adjustment_transaction_id", nullable = false, length = 64)
  private String adjustmentTransactionId;

  @Column(name = "adjustment_idempotency_key", nullable = false, length = 128)
  private String adjustmentIdempotencyKey;

  @Column(name = "conflicting_event_detected", nullable = false)
  private boolean conflictingEventDetected;

  @Column(name = "provenance", nullable = false, length = 32)
  private String provenance;

  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected AtmWithdrawalEntity() {}

  public static AtmWithdrawalEntity initiate(
      String transferId,
      String terminalId,
      BigDecimal requestedAmount,
      String currency,
      Instant now) {
    AtmWithdrawalEntity entity = new AtmWithdrawalEntity();
    entity.transferId = Objects.requireNonNull(transferId, "transferId");
    entity.terminalId = Objects.requireNonNull(terminalId, "terminalId");
    entity.requestedAmount = Objects.requireNonNull(requestedAmount, "requestedAmount");
    entity.currency = Objects.requireNonNull(currency, "currency");
    entity.hardwareState = "PENDING";
    entity.adjustmentTransactionId = transferId + "-adj";
    entity.adjustmentIdempotencyKey = "finsim:adjustment:" + transferId + ":reversal";
    entity.conflictingEventDetected = false;
    entity.provenance = "SYNTHETIC";
    entity.createdAt = now;
    entity.updatedAt = now;
    return entity;
  }

  public void recordOutcome(
      String hardwareState,
      BigDecimal dispensedAmount,
      BigDecimal unfulfilledAmount,
      String reasonCode,
      Instant at) {
    this.hardwareState = hardwareState;
    this.dispensedAmount = dispensedAmount;
    this.unfulfilledAmount = unfulfilledAmount;
    this.reasonCode = reasonCode;
    this.updatedAt = at;
  }

  public void markConflictingOutcome(String reasonCode, Instant at) {
    this.conflictingEventDetected = true;
    this.reasonCode = reasonCode;
    this.updatedAt = at;
  }

  public void updateHardwareState(String hardwareState, String reasonCode, Instant at) {
    this.hardwareState = hardwareState;
    if (reasonCode != null) {
      this.reasonCode = reasonCode;
    }
    this.updatedAt = at;
  }

  public boolean hasAuthoritativeOutcome() {
    return "DISPENSED".equals(hardwareState)
        || "PARTIALLY_DISPENSED".equals(hardwareState)
        || "NOT_DISPENSED".equals(hardwareState);
  }

  public String getTransferId() {
    return transferId;
  }

  public String getTerminalId() {
    return terminalId;
  }

  public BigDecimal getRequestedAmount() {
    return requestedAmount;
  }

  public BigDecimal getDispensedAmount() {
    return dispensedAmount;
  }

  public BigDecimal getUnfulfilledAmount() {
    return unfulfilledAmount;
  }

  public String getCurrency() {
    return currency;
  }

  public String getHardwareState() {
    return hardwareState;
  }

  public String getReasonCode() {
    return reasonCode;
  }

  public String getAdjustmentTransactionId() {
    return adjustmentTransactionId;
  }

  public String getAdjustmentIdempotencyKey() {
    return adjustmentIdempotencyKey;
  }

  public boolean isConflictingEventDetected() {
    return conflictingEventDetected;
  }

  public String getProvenance() {
    return provenance;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
