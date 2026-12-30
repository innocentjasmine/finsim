package io.github.mhnuk2007.finsim.sim;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Framework-independent engine for evaluating fault rules against outbound participant calls. */
public class FaultEvaluator {

  private static final Map<String, String> STAGE_ALIASES =
      Map.ofEntries(
          Map.entry("DEBIT", "DEBIT"),
          Map.entry("DEBIT_SOURCE", "DEBIT"),
          Map.entry("CREDIT", "CREDIT"),
          Map.entry("CREDIT_DESTINATION", "CREDIT"),
          Map.entry("RESOLVE_CREDIT", "CREDIT"),
          Map.entry("COMPENSATE_UNFULFILLED", "CREDIT"),
          Map.entry("REVERSAL", "REVERSAL"),
          Map.entry("RESOLVE_REVERSAL", "REVERSAL"),
          Map.entry("ATM_DISPENSE", "ATM_DISPENSE"),
          Map.entry("QUERY_DISPENSE", "QUERY_DISPENSE"));

  private final Map<String, DeterministicRandom> prngs = new ConcurrentHashMap<>();

  public record EvaluationResult(
      FaultDecision decision, Optional<FaultRule> originalRule, Optional<FaultRule> updatedRule) {

    public static EvaluationResult none() {
      return new EvaluationResult(FaultDecision.none(), Optional.empty(), Optional.empty());
    }
  }

  /**
   * With no call stage, only rules without a stage filter are eligible.
   *
   * @param rules the configured active rules to evaluate
   * @param targetInstitution the destination institution slug
   * @return the evaluation result containing the decision and updated rule if triggered
   */
  public synchronized EvaluationResult evaluate(List<FaultRule> rules, String targetInstitution) {
    return evaluate(rules, targetInstitution, null);
  }

  /**
   * Visits eligible rules in caller-supplied order. A probability miss falls through, and the first
   * trigger wins without advancing any later stream.
   *
   * @param rules the configured active rules to evaluate
   * @param targetInstitution the destination institution slug
   * @param stage optional outbound workflow stage or leg (e.g. DEBIT, CREDIT, credit_destination)
   * @return the evaluation result containing the decision and updated rule if triggered
   */
  public synchronized EvaluationResult evaluate(
      List<FaultRule> rules, String targetInstitution, String stage) {
    Objects.requireNonNull(rules, "rules must not be null");
    Objects.requireNonNull(targetInstitution, "targetInstitution must not be null");

    for (FaultRule rule : rules) {
      if (!rule.target().equalsIgnoreCase(targetInstitution)) {
        continue;
      }
      if (!matchesStage(rule.stage(), stage)) {
        continue;
      }
      if (!rule.isActive()) {
        continue;
      }

      if (shouldTrigger(rule)) {
        FaultDecision decision = toDecision(rule);
        FaultRule updatedRule;
        if (rule.remainingCount() != null) {
          updatedRule = rule.withRemainingCount(Math.max(0, rule.remainingCount() - 1));
        } else {
          updatedRule = rule;
        }
        return new EvaluationResult(decision, Optional.of(rule), Optional.of(updatedRule));
      }
    }

    return EvaluationResult.none();
  }

  private static boolean matchesStage(String ruleStage, String callStage) {
    if (ruleStage == null || ruleStage.isBlank()) {
      return true;
    }
    if (callStage == null || callStage.isBlank()) {
      return false;
    }
    if (ruleStage.equalsIgnoreCase(callStage)) {
      return true;
    }
    // Canonical aliases allow DSL rules (e.g. stage: CREDIT) to match orchestrator
    // stages
    // (credit_destination, resolve_credit), while specific rule stages remain
    // exact.
    String normalizedRule = ruleStage.trim().toUpperCase(Locale.ROOT);
    if (normalizedRule.equals("DEBIT")
        || normalizedRule.equals("CREDIT")
        || normalizedRule.equals("REVERSAL")) {
      String canonicalCall = STAGE_ALIASES.get(callStage.trim().toUpperCase(Locale.ROOT));
      return normalizedRule.equals(canonicalCall);
    }
    return false;
  }

  private boolean shouldTrigger(FaultRule rule) {
    if (rule.probability() >= 1.0) {
      return true;
    }
    if (rule.probability() <= 0.0) {
      return false;
    }

    DeterministicRandom prng =
        prngs.computeIfAbsent(rule.faultId(), id -> new DeterministicRandom(rule.seed()));
    return prng.nextDouble() < rule.probability();
  }

  private FaultDecision toDecision(FaultRule rule) {
    return switch (rule.type()) {
      case DELAY -> FaultDecision.delay(rule, rule.delayMs() != null ? rule.delayMs() : 0);
      case TIMEOUT -> FaultDecision.timeout(rule);
      case DUPLICATE_DELIVERY -> FaultDecision.duplicateDelivery(rule);
    };
  }

  public static boolean isSupportedStage(String stage) {
    if (stage == null || stage.isBlank()) {
      return false;
    }
    return STAGE_ALIASES.containsKey(stage.trim().toUpperCase(Locale.ROOT));
  }

  /** Capturable per-fault-rule PRNG state for snapshot/restore. */
  public record SnapshotState(Map<String, DeterministicRandom.State> prngStates) {
    public SnapshotState {
      Objects.requireNonNull(prngStates, "prngStates must not be null");
      prngStates = Collections.unmodifiableMap(new LinkedHashMap<>(prngStates));
    }
  }

  /** Capture an implicit seed even when a snapshot precedes the first eligible call. */
  public synchronized void initializeUnseededPrng(String faultId) {
    prngs.computeIfAbsent(faultId, ignored -> new DeterministicRandom(null));
  }

  public synchronized void resetPrng(String faultId) {
    prngs.remove(faultId);
  }

  public synchronized void resetAll() {
    prngs.clear();
  }

  /** Captures an immutable snapshot of all active fault rule PRNG positions. */
  public synchronized SnapshotState snapshotState() {
    Map<String, DeterministicRandom.State> copy = new TreeMap<>();
    prngs.forEach((faultId, rng) -> copy.put(faultId, rng.snapshotState()));
    return new SnapshotState(copy);
  }

  /** Replaces active fault rule PRNG positions with a previously captured snapshot. */
  public synchronized void restoreState(SnapshotState state) {
    installPrngInstances(buildPrngInstances(state));
  }

  static Map<String, DeterministicRandom> buildPrngInstances(SnapshotState state) {
    Objects.requireNonNull(state, "state must not be null");
    Map<String, DeterministicRandom> rebuilt = new LinkedHashMap<>();
    state
        .prngStates()
        .forEach(
            (faultId, rngState) -> rebuilt.put(faultId, DeterministicRandom.fromState(rngState)));
    return rebuilt;
  }

  synchronized void installPrngInstances(Map<String, DeterministicRandom> instances) {
    Objects.requireNonNull(instances, "instances must not be null");
    prngs.clear();
    prngs.putAll(instances);
  }
}
