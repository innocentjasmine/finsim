package io.github.mhnuk2007.finsim.transfer.web;

import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalDtos.AtmWithdrawalRequest;
import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalDtos.AtmWithdrawalResponse;
import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.TransferResponse;
import io.github.mhnuk2007.finsim.transfer.TransferService.TransferExecutionResult;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(
    name = "ATM Withdrawals",
    description = "ATM cash withdrawal orchestration and physical-before-financial reconciliation")
public class AtmWithdrawalController {

  private final AtmWithdrawalService withdrawalService;

  public AtmWithdrawalController(AtmWithdrawalService withdrawalService) {
    this.withdrawalService = withdrawalService;
  }

  @PostMapping("/api/v1/networks/{networkId}/atm/withdrawals")
  @Operation(
      summary = "Create an ATM cash withdrawal",
      description =
          "Executes or replays an idempotent ATM withdrawal backed by a customer debit, physical ATM dispense, and deterministic compensation")
  public ResponseEntity<TransferResponse> createWithdrawal(
      @Parameter(description = "Network identifier") @PathVariable("networkId") String networkId,
      @Parameter(description = "Client idempotency key")
          @RequestHeader(value = "Idempotency-Key", required = false)
          String idempotencyKey,
      @RequestBody AtmWithdrawalRequest request) {
    TransferExecutionResult result =
        withdrawalService.executeWithdrawal(networkId, idempotencyKey, request);
    TransferResponse response = TransferResponse.from(result.transfer());
    if (result.isReplay()) {
      return ResponseEntity.ok(response);
    }
    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  @GetMapping("/api/v1/atm/withdrawals/{transactionId}")
  @Operation(
      summary = "Get ATM withdrawal hardware and adjustment details",
      description =
          "Returns requested, dispensed, and unfulfilled amounts, hardware state, and conflict/adjustment tracking")
  public ResponseEntity<AtmWithdrawalResponse> getWithdrawal(
      @Parameter(description = "Withdrawal transaction identifier") @PathVariable("transactionId")
          String transactionId) {
    return ResponseEntity.ok(withdrawalService.getWithdrawal(transactionId));
  }

  @PostMapping("/api/v1/atm/withdrawals/{transactionId}/confirmations")
  @Operation(
      summary = "Deliver an ATM dispense confirmation notification",
      description =
          "Idempotently records authoritative DISPENSE_STATUS_CONFIRMED events or rejects conflicting physical outcomes (409 ATM_CONFLICTING_OUTCOME)")
  public ResponseEntity<AtmWithdrawalResponse> confirmDispense(
      @Parameter(description = "Withdrawal transaction identifier") @PathVariable("transactionId")
          String transactionId,
      @RequestBody AtmDispenseResponsePayload confirmation) {
    return ResponseEntity.ok(withdrawalService.confirmDispense(transactionId, confirmation));
  }
}
