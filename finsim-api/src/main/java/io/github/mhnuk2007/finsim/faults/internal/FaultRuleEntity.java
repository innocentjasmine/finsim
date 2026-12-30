package io.github.mhnuk2007.finsim.faults.internal;

import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultRule;
import io.github.mhnuk2007.finsim.sim.FaultType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "fault_rules")
public class FaultRuleEntity {

  @Id
  @Column(name = "id", length = 64)
  private String id;

  @Column(name = "target_institution", nullable = false, length = 64)
  private String targetInstitution;

  @Enumerated(EnumType.STRING)
  @Column(name = "fault_type", nullable = false, length = 32)
  private FaultType faultType;

  @Column(name = "delay_ms")
  private Integer delayMs;

  @Column(name = "probability", nullable = false)
  private double probability = 1.0;

  @Column(name = "remaining_count")
  private Integer remainingCount;

  @Column(name = "seed")
  private Long seed;

  @Column(name = "stage", length = 64)
  private String stage;

  @Enumerated(EnumType.STRING)
  @Column(name = "behavior", nullable = false, length = 48)
  private FaultBehavior behavior = FaultBehavior.BEFORE_PROCESSING;

  @Version
  @Column(name = "version", nullable = false)
  private long version;

  @Column(name = "registration_order", nullable = false, updatable = false)
  private long registrationOrder;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected FaultRuleEntity() {}

  public FaultRuleEntity(
      String id,
      String targetInstitution,
      FaultType faultType,
      Integer delayMs,
      double probability,
      Integer remainingCount,
      Long seed,
      Instant now) {
    this(
        id,
        targetInstitution,
        faultType,
        delayMs,
        probability,
        remainingCount,
        seed,
        null,
        FaultBehavior.BEFORE_PROCESSING,
        now);
  }

  public FaultRuleEntity(
      String id,
      String targetInstitution,
      FaultType faultType,
      Integer delayMs,
      double probability,
      Integer remainingCount,
      Long seed,
      String stage,
      FaultBehavior behavior,
      Instant now) {
    this(
        id,
        targetInstitution,
        faultType,
        delayMs,
        probability,
        remainingCount,
        seed,
        stage,
        behavior,
        now,
        0L);
  }

  public FaultRuleEntity(
      String id,
      String targetInstitution,
      FaultType faultType,
      Integer delayMs,
      double probability,
      Integer remainingCount,
      Long seed,
      String stage,
      FaultBehavior behavior,
      Instant now,
      long registrationOrder) {
    this.registrationOrder = registrationOrder;
    this.id = id;
    this.targetInstitution = targetInstitution;
    this.faultType = faultType;
    this.delayMs = delayMs;
    this.probability = probability;
    this.remainingCount = remainingCount;
    this.seed = seed;
    this.stage = stage;
    this.behavior = behavior != null ? behavior : FaultBehavior.BEFORE_PROCESSING;
    this.createdAt = now;
    this.updatedAt = now;
  }

  public String getId() {
    return id;
  }

  public String getTargetInstitution() {
    return targetInstitution;
  }

  public FaultType getFaultType() {
    return faultType;
  }

  public Integer getDelayMs() {
    return delayMs;
  }

  public double getProbability() {
    return probability;
  }

  public Integer getRemainingCount() {
    return remainingCount;
  }

  public void setRemainingCount(Integer remainingCount) {
    setRemainingCount(remainingCount, Instant.now());
  }

  public void setRemainingCount(Integer remainingCount, Instant now) {
    this.remainingCount = remainingCount;
    this.updatedAt = now != null ? now : Instant.now();
  }

  public Long getSeed() {
    return seed;
  }

  public String getStage() {
    return stage;
  }

  public FaultBehavior getBehavior() {
    return behavior;
  }

  public long getVersion() {
    return version;
  }

  public long getRegistrationOrder() {
    return registrationOrder;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public boolean isActive() {
    return remainingCount == null || remainingCount > 0;
  }

  public FaultRule toDomain() {
    return new FaultRule(
        id,
        targetInstitution,
        faultType,
        delayMs,
        probability,
        remainingCount,
        seed,
        stage,
        behavior != null ? behavior : FaultBehavior.BEFORE_PROCESSING);
  }
}
