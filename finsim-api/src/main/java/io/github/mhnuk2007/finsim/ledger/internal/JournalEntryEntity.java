package io.github.mhnuk2007.finsim.ledger.internal;

import io.github.mhnuk2007.finsim.core.JournalEntry;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import org.springframework.data.domain.Persistable;

/** Append-only journal entry header (never updated or deleted). */
@Entity
@Table(
    name = "journal_entries",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_journal_entries_run_idempotency",
            columnNames = {"simulation_run_id", "idempotency_key"}))
public class JournalEntryEntity implements Persistable<String> {

  @Id
  @Column(name = "id", length = 64)
  private String id;

  @Column(name = "simulation_run_id", nullable = false, length = 64)
  private String simulationRunId;

  @Column(name = "transaction_id", nullable = false, length = 64)
  private String transactionId;

  @Column(name = "idempotency_key", nullable = false, length = 128)
  private String idempotencyKey;

  @Enumerated(EnumType.STRING)
  @Column(name = "entry_type", nullable = false, length = 32)
  private JournalEntryType entryType;

  @Column(name = "reverses_entry_id", length = 64)
  private String reversesEntryId;

  @Column(name = "scenario_seed")
  private Long scenarioSeed;

  @Column(name = "virtual_timestamp", nullable = false)
  private Instant virtualTimestamp;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "description", nullable = false)
  private String description;

  @Column(name = "provenance", nullable = false, length = 32)
  private String provenance;

  @Transient private boolean isNew;

  protected JournalEntryEntity() {}

  public static JournalEntryEntity from(JournalEntry entry, Instant createdAt) {
    JournalEntryEntity entity = new JournalEntryEntity();
    entity.isNew = true;
    entity.id = entry.id();
    entity.simulationRunId = entry.simulationRunId();
    entity.transactionId = entry.transactionId();
    entity.idempotencyKey = entry.idempotencyKey();
    entity.entryType = entry.entryType();
    entity.reversesEntryId = entry.reversesEntryId();
    entity.scenarioSeed = entry.scenarioSeed();
    entity.virtualTimestamp = entry.virtualTimestamp();
    entity.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    entity.description = entry.description();
    entity.provenance = entry.provenance().name();
    return entity;
  }

  @PostLoad
  @PostPersist
  void markNotNew() {
    this.isNew = false;
  }

  @Override
  public boolean isNew() {
    return isNew;
  }

  @Override
  public String getId() {
    return id;
  }

  public String getSimulationRunId() {
    return simulationRunId;
  }

  public String getTransactionId() {
    return transactionId;
  }

  public String getIdempotencyKey() {
    return idempotencyKey;
  }

  public JournalEntryType getEntryType() {
    return entryType;
  }

  public String getReversesEntryId() {
    return reversesEntryId;
  }

  public Long getScenarioSeed() {
    return scenarioSeed;
  }

  public Instant getVirtualTimestamp() {
    return virtualTimestamp;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public String getDescription() {
    return description;
  }

  public String getProvenance() {
    return provenance;
  }
}
