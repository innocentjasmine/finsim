package io.github.mhnuk2007.finsim.transfer;

import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalDtos.AtmWithdrawalRequest;
import io.github.mhnuk2007.finsim.transfer.AtmWithdrawalDtos.AtmWithdrawalResponse;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ConflictingDispenseOutcomeException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.IdempotencyConflictException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.InvalidTransferRequestException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.MissingIdempotencyKeyException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ReconciliationRequiredException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotFoundException;
import io.github.mhnuk2007.finsim.transfer.TransferService.TransferExecutionResult;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalEntity;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalOrchestrator;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalRepository;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.TransferEntity;
import io.github.mhnuk2007.finsim.transfer.internal.TransferRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferStageEntity;
import io.github.mhnuk2007.finsim.transfer.internal.TransferStageRepository;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AtmWithdrawalService {

  private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");
  private static final Pattern AMOUNT_PATTERN = Pattern.compile("^\\d+(\\.\\d{1,8})?$");
  private static final BigDecimal MAX_EXCLUSIVE_AMOUNT = new BigDecimal("100000000000000");
  private static final int MAX_IDENTIFIER_LENGTH = 64;

  private final TransferRepository transferRepository;
  private final TransferStageRepository stageRepository;
  private final AtmWithdrawalRepository withdrawalRepository;
  private final AtmWithdrawalOrchestrator orchestrator;

  public AtmWithdrawalService(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      AtmWithdrawalRepository withdrawalRepository,
      AtmWithdrawalOrchestrator orchestrator) {
    this.transferRepository = transferRepository;
    this.stageRepository = stageRepository;
    this.withdrawalRepository = withdrawalRepository;
    this.orchestrator = orchestrator;
  }

  public TransferExecutionResult executeWithdrawal(
      String networkId, String idempotencyKey, AtmWithdrawalRequest request) {
    validateIdempotencyKey(idempotencyKey);
    validateRequest(networkId, request);

    Optional<TransferEntity> existingOpt = transferRepository.findByIdempotencyKey(idempotencyKey);
    if (existingOpt.isPresent()) {
      return handleExisting(existingOpt.get(), networkId, request);
    }

    // Generate 19-char transactionId (<= 60 chars per ADR 0002 so "<id>-adj" fits VARCHAR(64)).
    String transactionId = "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    try {
      Transfer transfer =
          orchestrator.orchestrate(transactionId, networkId, idempotencyKey, request);
      return new TransferExecutionResult(transfer, false);
    } catch (org.springframework.dao.DataIntegrityViolationException ex) {
      return transferRepository
          .findByIdempotencyKey(idempotencyKey)
          .map(existing -> handleExisting(existing, networkId, request))
          .orElseThrow(() -> ex);
    }
  }

  @Transactional(readOnly = true)
  public AtmWithdrawalResponse getWithdrawal(String transactionId) {
    TransferEntity transferEntity =
        transferRepository
            .findById(transactionId)
            .orElseThrow(() -> new TransferNotFoundException(transactionId));
    AtmWithdrawalEntity withdrawal =
        withdrawalRepository
            .findById(transactionId)
            .orElseThrow(() -> new TransferNotFoundException(transactionId));
    List<TransferStageEntity> stages = stageRepository.findByTransferIdOrderByIdAsc(transactionId);
    return AtmWithdrawalResponse.from(transferEntity.toDomain(stages), withdrawal);
  }

  @Transactional(noRollbackFor = ConflictingDispenseOutcomeException.class)
  public AtmWithdrawalResponse confirmDispense(
      String transactionId, AtmDispenseResponsePayload confirmation) {
    TransferEntity transferEntity =
        transferRepository
            .findById(transactionId)
            .orElseThrow(() -> new TransferNotFoundException(transactionId));
    AtmWithdrawalEntity withdrawal =
        withdrawalRepository
            .findById(transactionId)
            .orElseThrow(() -> new TransferNotFoundException(transactionId));
    List<TransferStageEntity> stages = stageRepository.findByTransferIdOrderByIdAsc(transactionId);
    Transfer transfer = transferEntity.toDomain(stages);
    AtmWithdrawalEntity updated = orchestrator.confirmDispense(transfer, withdrawal, confirmation);
    Transfer refreshed =
        transferRepository
            .findById(transactionId)
            .map(e -> e.toDomain(stageRepository.findByTransferIdOrderByIdAsc(transactionId)))
            .orElse(transfer);
    return AtmWithdrawalResponse.from(refreshed, updated);
  }

  private TransferExecutionResult handleExisting(
      TransferEntity existing, String networkId, AtmWithdrawalRequest request) {
    if (!matchesRequest(existing, networkId, request)) {
      throw new IdempotencyConflictException(
          "Idempotency-Key '%s' was already used with a different request payload."
              .formatted(existing.getIdempotencyKey()));
    }
    if (existing.getState() == TransferState.UNKNOWN) {
      throw new ReconciliationRequiredException(
          "Transfer '%s' outcome is UNKNOWN and must be resolved before retrying."
              .formatted(existing.getId()));
    }
    List<TransferStageEntity> stages =
        stageRepository.findByTransferIdOrderByIdAsc(existing.getId());
    return new TransferExecutionResult(existing.toDomain(stages), true);
  }

  private boolean matchesRequest(
      TransferEntity existing, String networkId, AtmWithdrawalRequest req) {
    if (!withdrawalRepository.existsById(existing.getId())) {
      return false;
    }
    Money reqMoney = Money.of(req.money().amount(), req.money().currency());
    return Objects.equals(existing.getNetworkId(), networkId)
        && Objects.equals(existing.getFromInstitution(), req.from().institutionId())
        && Objects.equals(existing.getFromAccount(), req.from().accountReference())
        && Objects.equals(existing.getToInstitution(), req.terminalId())
        && Objects.equals(existing.getToAccount(), "TERMINAL")
        && existing.getAmount().compareTo(reqMoney.amount()) == 0
        && Objects.equals(existing.getCurrency(), reqMoney.currency())
        && Objects.equals(existing.getReference(), req.reference());
  }

  private static void validateIdempotencyKey(String key) {
    if (key == null || key.isBlank() || key.length() < 8 || key.length() > 128) {
      throw new MissingIdempotencyKeyException(
          "Missing or invalid Idempotency-Key header: length must be between 8 and 128 characters.");
    }
  }

  private static void validateRequest(String networkId, AtmWithdrawalRequest req) {
    if (networkId == null || networkId.isBlank()) {
      throw new InvalidTransferRequestException("networkId must not be blank.");
    }
    if (req == null) {
      throw new InvalidTransferRequestException("ATM withdrawal request body is required.");
    }
    if (req.from() == null
        || req.from().institutionId() == null
        || req.from().institutionId().isBlank()
        || req.from().accountReference() == null
        || req.from().accountReference().isBlank()) {
      throw new InvalidTransferRequestException(
          "'from' institutionId and accountReference are required and must not be blank.");
    }
    if (req.from().institutionId().length() > MAX_IDENTIFIER_LENGTH
        || req.from().accountReference().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'from' institutionId and accountReference must not exceed "
              + MAX_IDENTIFIER_LENGTH
              + " characters.");
    }
    if (req.terminalId() == null || req.terminalId().isBlank()) {
      throw new InvalidTransferRequestException("'terminalId' is required and must not be blank.");
    }
    if (req.terminalId().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'terminalId' must not exceed " + MAX_IDENTIFIER_LENGTH + " characters.");
    }
    if (req.from().institutionId().equals(req.terminalId())) {
      throw new InvalidTransferRequestException(
          "Issuing bank institutionId and ATM terminalId must not be identical.");
    }
    if (req.money() == null
        || req.money().amount() == null
        || req.money().amount().isBlank()
        || req.money().currency() == null
        || req.money().currency().isBlank()) {
      throw new InvalidTransferRequestException("'money' amount and currency are required.");
    }
    if (!CURRENCY_PATTERN.matcher(req.money().currency()).matches()) {
      throw new InvalidTransferRequestException(
          "currency must be three uppercase letters: " + req.money().currency());
    }
    String amountText = req.money().amount();
    if (!AMOUNT_PATTERN.matcher(amountText).matches()) {
      throw new InvalidTransferRequestException(
          "amount must be a decimal string with up to 8 decimal places: " + amountText);
    }
    BigDecimal amt = new BigDecimal(amountText);
    if (amt.signum() <= 0) {
      throw new InvalidTransferRequestException("Withdrawal amount must be strictly positive.");
    }
    if (amt.compareTo(MAX_EXCLUSIVE_AMOUNT) >= 0) {
      throw new InvalidTransferRequestException(
          "amount exceeds maximum supported value (14 integer digits): " + amountText);
    }
    Currency iso;
    try {
      iso = Currency.getInstance(req.money().currency());
    } catch (IllegalArgumentException ex) {
      throw new InvalidTransferRequestException(
          "Unsupported ISO 4217 currency code: " + req.money().currency());
    }
    int minorUnits = iso.getDefaultFractionDigits();
    if (minorUnits >= 0 && Math.max(0, amt.stripTrailingZeros().scale()) > minorUnits) {
      throw new InvalidTransferRequestException(
          "Withdrawal amount exceeds currency %s minor-unit precision (%d decimals): %s"
              .formatted(req.money().currency(), minorUnits, amountText));
    }
    if (req.reference() == null || req.reference().isBlank()) {
      throw new InvalidTransferRequestException("'reference' is required and must not be blank.");
    }
    if (req.reference().length() > 140) {
      throw new InvalidTransferRequestException("reference must not exceed 140 characters.");
    }
  }
}
