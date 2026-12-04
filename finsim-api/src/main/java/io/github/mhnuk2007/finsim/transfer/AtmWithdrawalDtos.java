package io.github.mhnuk2007.finsim.transfer;

import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalEntity;

public final class AtmWithdrawalDtos {

  private AtmWithdrawalDtos() {}

  public record AtmWithdrawalRequest(
      AccountRefDto from, String terminalId, MoneyDto money, String reference) {}

  public record AtmWithdrawalResponse(
      String transactionId,
      String networkId,
      String terminalId,
      String state,
      String pendingAction,
      boolean needsManualReview,
      String requestedAmount,
      String dispensedAmount,
      String unfulfilledAmount,
      String currency,
      String hardwareState,
      String reasonCode,
      String adjustmentTransactionId,
      String adjustmentIdempotencyKey,
      boolean conflictingEventDetected,
      AccountRefDto from,
      String provenance) {

    public static AtmWithdrawalResponse from(Transfer transfer, AtmWithdrawalEntity withdrawal) {
      return new AtmWithdrawalResponse(
          transfer.getId(),
          transfer.getNetworkId(),
          withdrawal.getTerminalId(),
          transfer.getState().name(),
          transfer.getPendingAction() != null ? transfer.getPendingAction().name() : "NONE",
          transfer.isNeedsManualReview(),
          withdrawal.getRequestedAmount().toPlainString(),
          withdrawal.getDispensedAmount() != null
              ? withdrawal.getDispensedAmount().toPlainString()
              : null,
          withdrawal.getUnfulfilledAmount() != null
              ? withdrawal.getUnfulfilledAmount().toPlainString()
              : null,
          withdrawal.getCurrency(),
          withdrawal.getHardwareState(),
          withdrawal.getReasonCode(),
          withdrawal.getAdjustmentTransactionId(),
          withdrawal.getAdjustmentIdempotencyKey(),
          withdrawal.isConflictingEventDetected(),
          new AccountRefDto(
              transfer.getFrom().institutionId(), transfer.getFrom().accountReference()),
          withdrawal.getProvenance());
    }
  }
}
