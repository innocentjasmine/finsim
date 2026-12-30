package io.github.mhnuk2007.finsim.faults;

import io.github.mhnuk2007.finsim.faults.internal.FaultRuleEntity;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleRepository;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultDecision;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultRule;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator.WorkPermit;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class FaultService {

  private static final int MAX_EVALUATION_ATTEMPTS = 16;
  private static final Comparator<FaultRuleEntity> PRECEDENCE =
      Comparator.comparingLong(FaultRuleEntity::getRegistrationOrder)
          .thenComparing(FaultRuleEntity::getId);

  private final FaultRuleRepository repository;
  private final FaultEvaluator evaluator;
  private final Clock clock;
  private final TransactionOperations transactionOperations;
  private final ObjectProvider<SimulationCoordinator> coordinatorProvider;

  @Autowired
  public FaultService(
      FaultRuleRepository repository,
      Clock clock,
      PlatformTransactionManager transactionManager,
      ObjectProvider<SimulationCoordinator> coordinatorProvider) {
    this(
        repository,
        new FaultEvaluator(),
        clock,
        transactionManager != null
            ? new TransactionTemplate(transactionManager)
            : TransactionOperations.withoutTransaction(),
        coordinatorProvider);
  }

  public FaultService(
      FaultRuleRepository repository, Clock clock, PlatformTransactionManager transactionManager) {
    this(repository, clock, transactionManager, null);
  }

  public FaultService(FaultRuleRepository repository, Clock clock) {
    this(repository, new FaultEvaluator(), clock, TransactionOperations.withoutTransaction(), null);
  }

  public FaultService(FaultRuleRepository repository) {
    this(
        repository,
        new FaultEvaluator(),
        Clock.systemUTC(),
        TransactionOperations.withoutTransaction(),
        null);
  }

  public FaultService(FaultRuleRepository repository, FaultEvaluator evaluator, Clock clock) {
    this(repository, evaluator, clock, TransactionOperations.withoutTransaction(), null);
  }

  private FaultService(
      FaultRuleRepository repository,
      FaultEvaluator evaluator,
      Clock clock,
      TransactionOperations transactionOperations,
      ObjectProvider<SimulationCoordinator> coordinatorProvider) {
    this.repository = repository;
    this.evaluator = evaluator;
    this.clock = clock;
    this.transactionOperations = transactionOperations;
    this.coordinatorProvider = coordinatorProvider;
  }

  public FaultRuleDto register(FaultRuleDto request) {
    validate(request);

    String id = UUID.randomUUID().toString();
    String normalizedStage =
        (request.stage() != null && !request.stage().isBlank())
            ? request.stage().trim().toUpperCase(Locale.ROOT)
            : null;
    FaultBehavior behavior =
        request.behavior() != null ? request.behavior() : FaultBehavior.BEFORE_PROCESSING;

    try (WorkPermit ignored = acquireWorkPermit()) {
      return transactionOperations.execute(
          status -> {
            Instant now = Instant.now(clock);
            FaultRuleEntity entity =
                new FaultRuleEntity(
                    id,
                    request.target().trim(),
                    request.type(),
                    request.type() == FaultType.DELAY ? request.delayMs() : null,
                    request.probability() != null ? request.probability() : 1.0,
                    request.times(),
                    request.seed(),
                    normalizedStage,
                    behavior,
                    now,
                    repository.nextRegistrationOrder());

            FaultRuleEntity saved = repository.save(entity);
            evaluator.resetPrng(saved.getId());
            if (saved.getSeed() == null
                && saved.getProbability() > 0
                && saved.getProbability() < 1) {
              evaluator.initializeUnseededPrng(saved.getId());
            }
            return toDto(saved);
          });
    }
  }

  @Transactional(readOnly = true)
  public List<FaultRuleDto> listActive() {
    return orderedActive(repository.findInRegistrationOrder()).map(this::toDto).toList();
  }

  public boolean delete(String faultId) {
    try (WorkPermit ignored = acquireWorkPermit()) {
      Boolean deleted =
          transactionOperations.execute(
              status -> {
                Optional<FaultRuleEntity> existing = repository.findById(faultId);
                if (existing.isPresent()) {
                  repository.delete(existing.get());
                  evaluator.resetPrng(faultId);
                  return true;
                }
                return false;
              });
      return Boolean.TRUE.equals(deleted);
    }
  }

  public void clearAll() {
    try (WorkPermit ignored = acquireWorkPermit()) {
      transactionOperations.executeWithoutResult(
          status -> {
            repository.deleteAll();
            evaluator.resetAll();
          });
    }
  }

  private WorkPermit acquireWorkPermit() {
    SimulationCoordinator coordinator =
        coordinatorProvider != null ? coordinatorProvider.getIfAvailable() : null;
    if (coordinator != null) {
      return coordinator.acquireWorkPermit();
    }
    return new WorkPermit() {
      @Override
      public String simulationRunId() {
        return SimulationCoordinator.DEFAULT_RUN_ID;
      }

      @Override
      public void close() {}
    };
  }

  /** Exposes the shared {@link FaultEvaluator} for coordinator snapshot/restore wiring. */
  public FaultEvaluator evaluator() {
    return evaluator;
  }

  /** Captures all currently active fault rules for simulation snapshot persistence. */
  @Transactional(readOnly = true)
  public List<FaultRuleDto> snapshotActiveRules() {
    return listActive();
  }

  /**
   * Replaces persisted fault rules atomically during a simulation reset or snapshot restore without
   * resetting {@link FaultEvaluator} PRNG state (handled separately by coordinator commit).
   */
  @Transactional
  public void replaceRules(List<FaultRuleDto> rules) {
    repository.deleteAllInBatch();
    if (rules == null || rules.isEmpty()) {
      return;
    }
    Instant now = Instant.now(clock);
    // The array index is the durable relative order (including older snapshots).
    // Rebuild it explicitly so even batched inserts cannot change precedence.
    List<FaultRuleEntity> entities = new ArrayList<>(rules.size());
    for (FaultRuleDto dto : rules) {
      long position = (long) entities.size() - rules.size();
      entities.add(
          new FaultRuleEntity(
              dto.faultId(),
              dto.target().trim(),
              dto.type(),
              dto.type() == FaultType.DELAY ? dto.delayMs() : null,
              dto.probability() != null ? dto.probability() : 1.0,
              dto.times(),
              dto.seed(),
              dto.stage() != null && !dto.stage().isBlank()
                  ? dto.stage().trim().toUpperCase(Locale.ROOT)
                  : null,
              dto.behavior() != null ? dto.behavior() : FaultBehavior.BEFORE_PROCESSING,
              now,
              position));
    }
    repository.saveAll(entities);
  }

  public FaultDecision evaluateOutboundCall(String targetInstitution) {
    return evaluateOutboundCall(targetInstitution, null);
  }

  public FaultDecision evaluateOutboundCall(String targetInstitution, String stage) {
    if (targetInstitution == null || targetInstitution.isBlank()) {
      return FaultDecision.none();
    }
    String normalizedTarget = targetInstitution.trim();

    for (int attempt = 0; attempt < MAX_EVALUATION_ATTEMPTS; attempt++) {
      try {
        Optional<FaultDecision> outcome =
            transactionOperations.execute(status -> evaluateOnce(normalizedTarget, stage));
        if (outcome != null && outcome.isPresent()) {
          return outcome.get();
        }
      } catch (OptimisticLockingFailureException ignored) {
        // Concurrent fault evaluation consumed the rule or updated version; retry with fresh state.
      }
    }

    return FaultDecision.none();
  }

  private static Stream<FaultRuleEntity> orderedActive(List<FaultRuleEntity> rules) {
    return rules.stream().filter(FaultRuleEntity::isActive).sorted(PRECEDENCE);
  }

  private Optional<FaultDecision> evaluateOnce(String target, String stage) {
    List<FaultRuleEntity> entities = repository.findByTargetInstitutionIgnoreCase(target);
    List<FaultRule> activeRules = orderedActive(entities).map(FaultRuleEntity::toDomain).toList();

    if (activeRules.isEmpty()) {
      return Optional.of(FaultDecision.none());
    }

    FaultEvaluator.EvaluationResult result = evaluator.evaluate(activeRules, target, stage);
    if (result.decision().triggered() && result.updatedRule().isPresent()) {
      FaultRule updated = result.updatedRule().get();
      if (updated.remainingCount() != null) {
        int updatedRows =
            repository.decrementRemainingCountIfPositive(updated.faultId(), Instant.now(clock));
        if (updatedRows == 0) {
          return Optional.empty();
        }
      }
    }

    return Optional.of(result.decision());
  }

  private void validate(FaultRuleDto dto) {
    if (dto == null) {
      throw new IllegalArgumentException("Fault rule body is required.");
    }
    if (dto.target() == null || dto.target().isBlank()) {
      throw new IllegalArgumentException("Target institution is required.");
    }
    if (dto.target().trim().length() > 64) {
      throw new IllegalArgumentException("Target institution must be at most 64 characters.");
    }
    if (dto.type() == null) {
      throw new IllegalArgumentException("Fault type is required.");
    }
    if (dto.type() == FaultType.DELAY) {
      if (dto.delayMs() == null || dto.delayMs() < 0) {
        throw new IllegalArgumentException("delayMs must be non-negative for DELAY fault type.");
      }
    }
    if (dto.probability() != null && (dto.probability() < 0.0 || dto.probability() > 1.0)) {
      throw new IllegalArgumentException("probability must be between 0.0 and 1.0 inclusive.");
    }
    if (dto.times() != null && dto.times() <= 0) {
      throw new IllegalArgumentException("times must be greater than 0 if specified.");
    }
    if (dto.stage() != null && !dto.stage().isBlank()) {
      String trimmedStage = dto.stage().trim();
      if (trimmedStage.length() > 64) {
        throw new IllegalArgumentException("stage must be at most 64 characters.");
      }
      if (!FaultEvaluator.isSupportedStage(trimmedStage)) {
        throw new IllegalArgumentException(
            "Unsupported fault stage '%s'. Supported stages: DEBIT, DEBIT_SOURCE, CREDIT, CREDIT_DESTINATION, RESOLVE_CREDIT, REVERSAL, RESOLVE_REVERSAL, ATM_DISPENSE, QUERY_DISPENSE, COMPENSATE_UNFULFILLED."
                .formatted(trimmedStage));
      }
    }
    if (dto.behavior() == FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING
        && dto.type() != FaultType.TIMEOUT) {
      throw new IllegalArgumentException(
          "RESPONSE_LOST_AFTER_PROCESSING behavior is only supported for TIMEOUT faults.");
    }
  }

  private FaultRuleDto toDto(FaultRuleEntity entity) {
    return new FaultRuleDto(
        entity.getId(),
        entity.getTargetInstitution(),
        entity.getFaultType(),
        entity.getDelayMs(),
        entity.getProbability(),
        entity.getRemainingCount(),
        entity.getSeed(),
        entity.getStage(),
        entity.getBehavior() != null ? entity.getBehavior() : FaultBehavior.BEFORE_PROCESSING);
  }
}
