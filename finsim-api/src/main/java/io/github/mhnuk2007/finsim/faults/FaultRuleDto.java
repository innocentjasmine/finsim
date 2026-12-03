package io.github.mhnuk2007.finsim.faults;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultType;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record FaultRuleDto(
    String faultId,
    String target,
    FaultType type,
    Integer delayMs,
    Double probability,
    Integer times,
    Long seed,
    String stage,
    FaultBehavior behavior) {

  public FaultRuleDto {
    if (probability == null) {
      probability = 1.0;
    }
    if (stage != null) {
      stage = stage.isBlank() ? null : stage.trim();
    }
    if (behavior == null) {
      behavior = FaultBehavior.BEFORE_PROCESSING;
    }
  }

  public FaultRuleDto(
      String faultId,
      String target,
      FaultType type,
      Integer delayMs,
      Double probability,
      Integer times,
      Long seed) {
    this(
        faultId,
        target,
        type,
        delayMs,
        probability,
        times,
        seed,
        null,
        FaultBehavior.BEFORE_PROCESSING);
  }

  public static FaultRuleDto of(
      String faultId,
      String target,
      FaultType type,
      Integer delayMs,
      Double probability,
      Integer times,
      Long seed) {
    return new FaultRuleDto(faultId, target, type, delayMs, probability, times, seed);
  }

  public static FaultRuleDto of(
      String faultId,
      String target,
      FaultType type,
      Integer delayMs,
      Double probability,
      Integer times,
      Long seed,
      String stage,
      FaultBehavior behavior) {
    return new FaultRuleDto(
        faultId, target, type, delayMs, probability, times, seed, stage, behavior);
  }
}
