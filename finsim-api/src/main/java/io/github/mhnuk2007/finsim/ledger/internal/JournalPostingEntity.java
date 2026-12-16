package io.github.mhnuk2007.finsim.ledger.internal;

import io.github.mhnuk2007.finsim.core.JournalPosting;
import io.github.mhnuk2007.finsim.core.LedgerInvariants;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.core.Provenance;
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
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import org.springframework.data.domain.Persistable;

/** Append-only journal posting leg (never updated or deleted). */
@Entity
@Table(
    name = "journal_postings",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_posting_sequence",
            columnNames = {"journal_entry_id", "sequence_num"}))
public class JournalPostingEntity implements Persistable<String> {

  @Id
  @Column(name = "id", length = 64)
  private String id;

  @Column(name = "simulation_run_id", nullable = false, length = 64)
  private String simulationRunId;

  @Column(name = "journal_entry_id", nullable = false, length = 64)
  private String journalEntryId;

  @Column(name = "account_id", nullable = false, length = 64)
  private String accountId;

  @Enumerated(EnumType.STRING)
  @Column(name = "direction", nullable = false, length = 6)
  private PostingDirection direction;

  @Column(name = "amount", nullable = false, precision = 22, scale = 8)
  private BigDecimal amount;

  @Column(name = "currency", nullable = false, length = 3)
  private String currency;

  @Column(name = "sequence_num", nullable = false)
  private int sequenceNum;

  @Column(name = "provenance", nullable = false, length = 32)
  private String provenance;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Transient private boolean isNew;

  protected JournalPostingEntity() {}

  public static JournalPostingEntity of(
      JournalPosting posting,
      String simulationRunId,
      String journalEntryId,
      String accountId,
      Instant createdAt) {
    JournalPostingEntity entity = new JournalPostingEntity();
    entity.isNew = true;
    entity.id = posting.id();
    entity.simulationRunId = Objects.requireNonNull(simulationRunId, "simulationRunId");
    entity.journalEntryId = Objects.requireNonNull(journalEntryId, "journalEntryId");
    entity.accountId = Objects.requireNonNull(accountId, "accountId");
    entity.direction = posting.direction();
    entity.amount = LedgerInvariants.normalize(posting.money().amount());
    entity.currency = posting.money().currency();
    entity.sequenceNum = posting.sequenceNum();
    entity.provenance = Provenance.SYNTHETIC.name();
    entity.createdAt = Objects.requireNonNull(createdAt, "createdAt");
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

  public String getJournalEntryId() {
    return journalEntryId;
  }

  public String getAccountId() {
    return accountId;
  }

  public PostingDirection getDirection() {
    return direction;
  }

  public BigDecimal getAmount() {
    return LedgerInvariants.normalize(amount);
  }

  public String getCurrency() {
    return currency;
  }

  public int getSequenceNum() {
    return sequenceNum;
  }

  public String getProvenance() {
    return provenance;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
