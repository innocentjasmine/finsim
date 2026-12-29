package io.github.mhnuk2007.finsim.simulation.internal;

import io.github.mhnuk2007.finsim.sim.SimulationLifecycleState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/** Single-row persistence entity tracking the active simulation run ID and lifecycle status. */
@Entity
@Table(name = "simulation_state")
public class SimulationStateEntity {

  public static final int SINGLETON_ID = 1;

  @Id
  @Column(name = "id")
  private Integer id = SINGLETON_ID;

  @Column(name = "active_run_id", nullable = false, length = 64)
  private String activeRunId;

  @Column(name = "source_run_id", length = 64)
  private String sourceRunId;

  @Enumerated(EnumType.STRING)
  @Column(name = "lifecycle_status", nullable = false, length = 32)
  private SimulationLifecycleState lifecycleStatus;

  @Column(name = "boot_id", nullable = false, length = 64)
  private String bootId;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected SimulationStateEntity() {}

  public SimulationStateEntity(
      String activeRunId,
      SimulationLifecycleState lifecycleStatus,
      String bootId,
      Instant updatedAt) {
    this.id = SINGLETON_ID;
    this.activeRunId = Objects.requireNonNull(activeRunId, "activeRunId");
    this.lifecycleStatus = Objects.requireNonNull(lifecycleStatus, "lifecycleStatus");
    this.bootId = Objects.requireNonNull(bootId, "bootId");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public void beginActivation(String sourceRunId, String targetRunId, Instant now) {
    this.sourceRunId = Objects.requireNonNull(sourceRunId, "sourceRunId");
    this.activeRunId = Objects.requireNonNull(targetRunId, "targetRunId");
    this.lifecycleStatus = SimulationLifecycleState.RESTORE_PENDING;
    this.updatedAt = now;
  }

  public String getSourceRunId() {
    return sourceRunId;
  }

  public void update(
      String activeRunId,
      SimulationLifecycleState lifecycleStatus,
      String bootId,
      Instant updatedAt) {
    this.sourceRunId = null;
    this.activeRunId = Objects.requireNonNull(activeRunId, "activeRunId");
    this.lifecycleStatus = Objects.requireNonNull(lifecycleStatus, "lifecycleStatus");
    this.bootId = Objects.requireNonNull(bootId, "bootId");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public Integer getId() {
    return id;
  }

  public String getActiveRunId() {
    return activeRunId;
  }

  public SimulationLifecycleState getLifecycleStatus() {
    return lifecycleStatus;
  }

  public String getBootId() {
    return bootId;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
