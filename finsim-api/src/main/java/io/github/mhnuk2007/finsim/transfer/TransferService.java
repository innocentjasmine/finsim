package io.github.mhnuk2007.finsim.transfer;

import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator.WorkPermit;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.TraceResponse;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.IdempotencyConflictException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.InvalidTransferRequestException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.MissingIdempotencyKeyException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ReconciliationRequiredException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotFoundException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotResolvableException;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalEntity;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalOrchestrator;
import io.github.mhnuk2007.finsim.transfer.internal.AtmWithdrawalRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferEntity;
import io.github.mhnuk2007.finsim.transfer.internal.TransferOrchestrator;
import io.github.mhnuk2007.finsim.transfer.internal.TransferRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferStageEntity;
import io.github.mhnuk2007.finsim.transfer.internal.TransferStageRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferTraceRecorder;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransferService {

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public TransferDtos.TransferPage listTransfers(
      String networkId,
      String state,
      String institutionId,
      String simulationRunId,
      int limit,
      int offset) {
    if (limit < 1 || limit > 100 || offset < 0) {
      throw new IllegalArgumentException("Invalid pagination bounds.");
    }
    if (simulationRunId != null && (simulationRunId.isBlank() || simulationRunId.length() > 64)) {
      throw new IllegalArgumentException("Invalid simulationRunId.");
    }
    String runId =
        simulationRunId == null
            ? SimulationRunContext.resolveRunId(runContext)
            : simulationRunId.trim();
    String network = networkId == null || networkId.isBlank() ? null : networkId.trim();
    String institution =
        institutionId == null || institutionId.isBlank() ? null : institutionId.trim();
    String transferState =
        state == null || state.isBlank() ? null : TransferState.valueOf(state.trim()).name();
    long total = transferRepository.countPage(runId, network, transferState, institution);
    var items =
        transferRepository
            .listPage(runId, network, transferState, institution, limit, offset)
            .stream()
            .map(TransferDtos.TransferSummary::from)
            .toList();
    return new TransferDtos.TransferPage(items, total, limit, offset);
  }

  private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");
  private static final Pattern AMOUNT_PATTERN = Pattern.compile("^\\d+(\\.\\d{1,8})?$");
  private static final BigDecimal MAX_EXCLUSIVE_AMOUNT = new BigDecimal("100000000000000");
  private static final int MAX_IDENTIFIER_LENGTH = 64;

  public record TransferExecutionResult(Transfer transfer, boolean isReplay) {}

  private final TransferRepository transferRepository;
  private final TransferStageRepository stageRepository;
  private final TransferOrchestrator orchestrator;
  private final TransferTraceRecorder traceRecorder;
  private final AtmWithdrawalRepository atmWithdrawalRepository;
  private final AtmWithdrawalOrchestrator atmWithdrawalOrchestrator;
  private final SimulationRunContext runContext;

  @Autowired
  public TransferService(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      TransferOrchestrator orchestrator,
      TransferTraceRecorder traceRecorder,
      AtmWithdrawalRepository atmWithdrawalRepository,
      AtmWithdrawalOrchestrator atmWithdrawalOrchestrator,
      SimulationRunContext runContext) {
    this.transferRepository = transferRepository;
    this.stageRepository = stageRepository;
    this.orchestrator = orchestrator;
    this.traceRecorder = traceRecorder;
    this.atmWithdrawalRepository = atmWithdrawalRepository;
    this.atmWithdrawalOrchestrator = atmWithdrawalOrchestrator;
    this.runContext = runContext;
  }

  public TransferService(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      TransferOrchestrator orchestrator,
      TransferTraceRecorder traceRecorder,
      AtmWithdrawalRepository atmWithdrawalRepository,
      AtmWithdrawalOrchestrator atmWithdrawalOrchestrator) {
    this(
        transferRepository,
        stageRepository,
        orchestrator,
        traceRecorder,
        atmWithdrawalRepository,
        atmWithdrawalOrchestrator,
        null);
  }

  public TransferService(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      TransferOrchestrator orchestrator,
      TransferTraceRecorder traceRecorder) {
    this(transferRepository, stageRepository, orchestrator, traceRecorder, null, null, null);
  }

  public TransferService(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      TransferOrchestrator orchestrator) {
    this(transferRepository, stageRepository, orchestrator, null, null, null, null);
  }

  @Autowired(required = false)
  private AuthorizationCaptureResolution authorizationCaptureResolution;

  @Autowired(required = false)
  private Clock clock;

  @Value("${finsim.transfer.stale-in-progress-after:PT30S}")
  private Duration staleInProgressAfter = Duration.ofSeconds(30);

  private Instant now() {
    return (clock != null ? clock : Clock.systemUTC()).instant();
  }

  private Duration effectiveStaleAfter() {
    return staleInProgressAfter != null && !staleInProgressAfter.isNegative()
        ? staleInProgressAfter
        : Duration.ofSeconds(30);
  }

  private boolean isStaleInProgress(TransferEntity entity, Instant currentTime) {
    if (entity.getState() != TransferState.IN_PROGRESS || entity.getUpdatedAt() == null) {
      return false;
    }
    return !entity.getUpdatedAt().isAfter(currentTime.minus(effectiveStaleAfter()));
  }

  private String describeStaleEvidence(TransferEntity entity, Instant currentTime) {
    Duration age =
        entity.getUpdatedAt() != null
            ? Duration.between(entity.getUpdatedAt(), currentTime)
            : Duration.ZERO;
    String stage = entity.getCurrentStage() != null ? entity.getCurrentStage() : "unknown";
    return "age=%ds, lastStage=%s, runId=%s"
        .formatted(Math.max(0L, age.getSeconds()), stage, entity.getSimulationRunId());
  }

  /**
   * Executes or replays a transfer on a network with strict idempotency guarantees.
   *
   * @param networkId target network slug (e.g. "sandbox")
   * @param idempotencyKey client-supplied key (8 to 128 characters)
   * @param request transfer request payload
   * @return execution result containing the Transfer domain model and a replay flag
   */
  public TransferExecutionResult executeTransfer(
      String networkId, String idempotencyKey, CreateTransferRequest request) {

    validateIdempotencyKey(idempotencyKey);
    validateRequest(networkId, request);

    try (WorkPermit permit = SimulationRunContext.acquirePermitOrDefault(runContext)) {
      String runId = permit.simulationRunId();

      // 1. Check if an execution with this idempotency key already exists in the active run
      Optional<TransferEntity> existingOpt =
          transferRepository.findBySimulationRunIdAndIdempotencyKey(runId, idempotencyKey);
      if (existingOpt.isPresent()) {
        return handleExisting(existingOpt.get(), networkId, request);
      }

      // 2. New transfer: generate unique transactionId and orchestrate payment legs
      String transactionId = "tx-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
      try {
        Transfer transfer =
            orchestrator.orchestrate(transactionId, networkId, idempotencyKey, request);
        return new TransferExecutionResult(transfer, false);
      } catch (org.springframework.dao.DataIntegrityViolationException ex) {
        // In case of concurrent request with the same idempotency key
        return transferRepository
            .findBySimulationRunIdAndIdempotencyKey(runId, idempotencyKey)
            .map(existing -> handleExisting(existing, networkId, request))
            .orElseThrow(() -> ex);
      }
    }
  }

  private TransferExecutionResult handleExisting(
      TransferEntity existing, String networkId, CreateTransferRequest request) {
    // The destination can match a withdrawal exactly. Its companion row identifies the operation.
    if (!matchesRequest(existing, networkId, request)
        || (atmWithdrawalRepository != null
            && atmWithdrawalRepository.existsById(existing.getId()))) {
      throw new IdempotencyConflictException(
          "Idempotency-Key '%s' was already used with a different request payload."
              .formatted(existing.getIdempotencyKey()));
    }

    // If the transfer is in UNKNOWN state (or stale IN_PROGRESS), retrying is blocked until
    // resolved.
    if (existing.getState() == TransferState.UNKNOWN) {
      throw new ReconciliationRequiredException(
          "Transfer '%s' outcome is UNKNOWN and must be resolved before retrying."
              .formatted(existing.getId()));
    }
    Instant currentTime = now();
    if (isStaleInProgress(existing, currentTime)) {
      throw new ReconciliationRequiredException(
          "Transfer '%s' is stale IN_PROGRESS (%s) and must be resolved before retrying."
              .formatted(existing.getId(), describeStaleEvidence(existing, currentTime)));
    }

    // Replay of an identical request
    List<TransferStageEntity> stages =
        stageRepository.findByTransferIdOrderByIdAsc(existing.getId());
    return new TransferExecutionResult(existing.toDomain(stages), true);
  }

  /** Retrieves an existing transfer and its full stage history by transaction ID. */
  @Transactional(readOnly = true)
  public Transfer getTransfer(String transactionId) {
    TransferEntity entity =
        transferRepository
            .findById(transactionId)
            .orElseThrow(() -> new TransferNotFoundException(transactionId));
    List<TransferStageEntity> stages = stageRepository.findByTransferIdOrderByIdAsc(transactionId);
    return entity.toDomain(stages);
  }

  /** Retrieves the execution trace for a transfer by transaction ID. */
  @Transactional(readOnly = true)
  public TraceResponse getTrace(String transactionId) {
    if (!transferRepository.existsById(transactionId)) {
      throw new TransferNotFoundException(transactionId);
    }
    if (traceRecorder == null) {
      return new TraceResponse(transactionId, List.of());
    }
    return traceRecorder.getTrace(transactionId);
  }

  /**
   * Resolves an ambiguous (UNKNOWN) transfer according to the rules in ADR 0001.
   *
   * @param transactionId unique transaction id
   * @return the resolved transfer in its terminal or updated state
   */
  public Transfer resolveTransfer(String transactionId) {
    try (WorkPermit ignored = SimulationRunContext.acquirePermitOrDefault(runContext)) {
      if (authorizationCaptureResolution != null) {
        Optional<Transfer> capture = authorizationCaptureResolution.resolveCapture(transactionId);
        if (capture.isPresent()) {
          return capture.get();
        }
      }
      TransferEntity entity =
          transferRepository
              .findById(transactionId)
              .orElseThrow(() -> new TransferNotFoundException(transactionId));
      if (entity.getState() == TransferState.IN_PROGRESS) {
        Instant currentTime = now();
        if (!isStaleInProgress(entity, currentTime)) {
          throw new TransferNotResolvableException(
              "Transfer '%s' is still IN_PROGRESS (%s) and cannot be reclaimed yet."
                  .formatted(transactionId, describeStaleEvidence(entity, currentTime)));
        }
        String evidence = describeStaleEvidence(entity, currentTime);
        int claimed =
            transferRepository.claimStaleInProgress(
                transactionId,
                TransferState.IN_PROGRESS,
                TransferState.UNKNOWN,
                currentTime.minus(effectiveStaleAfter()),
                entity.getVersion(),
                currentTime);
        entity =
            transferRepository
                .findById(transactionId)
                .orElseThrow(() -> new TransferNotFoundException(transactionId));
        if (claimed == 0) {
          List<TransferStageEntity> latestStages =
              stageRepository.findByTransferIdOrderByIdAsc(transactionId);
          return entity.toDomain(latestStages);
        }
        if (traceRecorder != null) {
          traceRecorder.recordStage(transactionId, "stale_recovery", currentTime);
          traceRecorder.recordStateChange(
              transactionId,
              "stale_recovery",
              TransferState.IN_PROGRESS,
              TransferState.UNKNOWN,
              currentTime);
        }
        List<TransferStageEntity> claimedStages =
            stageRepository.findByTransferIdOrderByIdAsc(transactionId);
        Transfer claimedTransfer = entity.toDomain(claimedStages);
        claimedTransfer.recordStage(
            "stale_recovery",
            io.github.mhnuk2007.finsim.core.StageOutcome.UNKNOWN,
            "Claimed stale IN_PROGRESS attempt for reconciliation (" + evidence + ")",
            currentTime);
        orchestrator.persistTransfer(claimedTransfer);
        entity =
            transferRepository
                .findById(transactionId)
                .orElseThrow(() -> new TransferNotFoundException(transactionId));
      }
      List<TransferStageEntity> stages =
          stageRepository.findByTransferIdOrderByIdAsc(transactionId);
      Transfer transfer = entity.toDomain(stages);
      if (transfer.getState().isTerminal()) {
        return transfer;
      }
      if (transfer.getState() != TransferState.UNKNOWN) {
        throw new TransferNotResolvableException(
            "Transfer '%s' is in state '%s' and cannot be resolved (only UNKNOWN or stale IN_PROGRESS transfers can be resolved)."
                .formatted(transactionId, transfer.getState()));
      }
      try {
        return SimulationRunContext.executeWithRunIdOrDefault(
            runContext,
            entity.getSimulationRunId(),
            () -> {
              if (atmWithdrawalRepository != null && atmWithdrawalOrchestrator != null) {
                Optional<AtmWithdrawalEntity> atmOpt =
                    atmWithdrawalRepository.findById(transactionId);
                if (atmOpt.isPresent()) {
                  return atmWithdrawalOrchestrator.resolve(transfer, atmOpt.get());
                }
              }
              return orchestrator.resolve(transfer);
            });
      } catch (org.springframework.dao.OptimisticLockingFailureException
          | jakarta.persistence.OptimisticLockException ex) {
        // A concurrent /resolve won the race. /resolve takes no Idempotency-Key, so this is not an
        // idempotency conflict. Return the latest committed state, whether terminal or still
        // UNKNOWN (for example with an updated pendingAction); the caller may resolve again.
        return getTransfer(transactionId);
      }
    }
  }

  private static void validateIdempotencyKey(String key) {
    if (key == null || key.isBlank() || key.length() < 8 || key.length() > 128) {
      throw new MissingIdempotencyKeyException(
          "Missing or invalid Idempotency-Key header: length must be between 8 and 128 characters.");
    }
  }

  private static void validateRequest(String networkId, CreateTransferRequest req) {
    if (networkId == null || networkId.isBlank()) {
      throw new InvalidTransferRequestException("networkId must not be blank.");
    }
    if (req == null) {
      throw new InvalidTransferRequestException("Transfer request body is required.");
    }
    if (req.from() == null
        || req.from().institutionId() == null
        || req.from().institutionId().isBlank()
        || req.from().accountReference() == null
        || req.from().accountReference().isBlank()) {
      throw new InvalidTransferRequestException(
          "'from' institutionId and accountReference are required and must not be blank.");
    }
    if (req.from().institutionId().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'from' institutionId must not exceed " + MAX_IDENTIFIER_LENGTH + " characters.");
    }
    if (req.from().accountReference().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'from' accountReference must not exceed " + MAX_IDENTIFIER_LENGTH + " characters.");
    }
    if (req.to() == null
        || req.to().institutionId() == null
        || req.to().institutionId().isBlank()
        || req.to().accountReference() == null
        || req.to().accountReference().isBlank()) {
      throw new InvalidTransferRequestException(
          "'to' institutionId and accountReference are required and must not be blank.");
    }
    if (req.to().institutionId().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'to' institutionId must not exceed " + MAX_IDENTIFIER_LENGTH + " characters.");
    }
    if (req.to().accountReference().length() > MAX_IDENTIFIER_LENGTH) {
      throw new InvalidTransferRequestException(
          "'to' accountReference must not exceed " + MAX_IDENTIFIER_LENGTH + " characters.");
    }
    if (req.from().institutionId().equals(req.to().institutionId())
        && req.from().accountReference().equals(req.to().accountReference())) {
      throw new InvalidTransferRequestException(
          "Source and destination accounts must not be identical.");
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
      throw new InvalidTransferRequestException("Transfer amount must be strictly positive.");
    }
    if (amt.compareTo(MAX_EXCLUSIVE_AMOUNT) >= 0) {
      throw new InvalidTransferRequestException(
          "amount exceeds maximum supported value (14 integer digits): " + amountText);
    }
    if (req.reference() == null || req.reference().isBlank()) {
      throw new InvalidTransferRequestException("'reference' is required and must not be blank.");
    }
    if (req.reference().length() > 140) {
      throw new InvalidTransferRequestException("reference must not exceed 140 characters.");
    }
  }

  private static boolean matchesRequest(
      TransferEntity entity, String networkId, CreateTransferRequest req) {
    if (!entity.getNetworkId().equals(networkId)) {
      return false;
    }
    if (!entity.getFromInstitution().equals(req.from().institutionId())
        || !entity.getFromAccount().equals(req.from().accountReference())) {
      return false;
    }
    if (!entity.getToInstitution().equals(req.to().institutionId())
        || !entity.getToAccount().equals(req.to().accountReference())) {
      return false;
    }
    BigDecimal reqAmount = new BigDecimal(req.money().amount());
    if (entity.getAmount().compareTo(reqAmount) != 0) {
      return false;
    }
    if (!entity.getCurrency().equalsIgnoreCase(req.money().currency())) {
      return false;
    }
    return Objects.equals(entity.getReference(), req.reference());
  }
}
