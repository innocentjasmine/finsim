package io.github.mhnuk2007.finsim.ledger;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntry;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.JournalPosting;
import io.github.mhnuk2007.finsim.core.LedgerInvariants;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.core.Provenance;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AccountBalanceView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AuditDiscrepancy;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.JournalEntryView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.JournalPostingView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.LedgerAuditReport;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.AccountNotFoundException;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.DuplicateJournalIdempotencyException;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.InsufficientAvailableBalanceException;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.InsufficientReservedBalanceException;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.JournalEntryNotFoundException;
import io.github.mhnuk2007.finsim.ledger.internal.AccountEntity;
import io.github.mhnuk2007.finsim.ledger.internal.AccountRepository;
import io.github.mhnuk2007.finsim.ledger.internal.JournalEntryEntity;
import io.github.mhnuk2007.finsim.ledger.internal.JournalEntryRepository;
import io.github.mhnuk2007.finsim.ledger.internal.JournalPostingEntity;
import io.github.mhnuk2007.finsim.ledger.internal.JournalPostingRepository;
import io.github.mhnuk2007.finsim.ledger.internal.JournalPostingRepository.AccountPostingAggregate;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional double-entry ledger service enforcing balanced journals, append-only postings,
 * per-run lineage, materialized balance conservation ({@code available + reserved = total}), and
 * hold reservation lifecycle.
 */
@Service
public class LedgerService {

  public static final String FIXTURE_EQUITY_INSTITUTION = "FIXTURE_EQUITY";
  public static final String FIXTURE_EQUITY_ACCOUNT = "OPENING_BALANCE";
  public static final AccountRef FIXTURE_EQUITY =
      AccountRef.of(FIXTURE_EQUITY_INSTITUTION, FIXTURE_EQUITY_ACCOUNT);

  public static final String CLEARING_INSTITUTION = "FINSIM_CLEARING";
  public static final String TRANSFER_CLEARING_ACCOUNT = "IN_FLIGHT";
  public static final String ATM_CLEARING_ACCOUNT = "ATM_DISPENSE";
  public static final AccountRef TRANSFER_CLEARING =
      AccountRef.of(CLEARING_INSTITUTION, TRANSFER_CLEARING_ACCOUNT);
  public static final AccountRef ATM_CLEARING =
      AccountRef.of(CLEARING_INSTITUTION, ATM_CLEARING_ACCOUNT);

  private final AccountRepository accountRepository;
  private final JournalEntryRepository journalEntryRepository;
  private final JournalPostingRepository journalPostingRepository;
  private final VirtualClock virtualClock;
  private final Clock wallClock;
  private final TransactionOperations transactionOperations;
  private final JdbcTemplate jdbcTemplate;

  @Autowired
  public LedgerService(
      AccountRepository accountRepository,
      JournalEntryRepository journalEntryRepository,
      JournalPostingRepository journalPostingRepository,
      VirtualClock virtualClock,
      Clock wallClock,
      PlatformTransactionManager transactionManager,
      JdbcTemplate jdbcTemplate) {
    this.accountRepository = accountRepository;
    this.journalEntryRepository = journalEntryRepository;
    this.journalPostingRepository = journalPostingRepository;
    this.virtualClock = virtualClock;
    this.wallClock = wallClock != null ? wallClock : Clock.systemUTC();
    this.transactionOperations =
        transactionManager != null
            ? new TransactionTemplate(transactionManager)
            : TransactionOperations.withoutTransaction();
    this.jdbcTemplate = jdbcTemplate;
  }

  public LedgerService(
      AccountRepository accountRepository,
      JournalEntryRepository journalEntryRepository,
      JournalPostingRepository journalPostingRepository,
      VirtualClock virtualClock,
      Clock wallClock,
      PlatformTransactionManager transactionManager) {
    this(
        accountRepository,
        journalEntryRepository,
        journalPostingRepository,
        virtualClock,
        wallClock,
        transactionManager,
        null);
  }

  private record AccountKey(String institutionId, String accountReference, String currency)
      implements Comparable<AccountKey> {
    private static final Comparator<AccountKey> ORDER =
        Comparator.comparing(AccountKey::institutionId)
            .thenComparing(AccountKey::accountReference)
            .thenComparing(AccountKey::currency);

    @Override
    public int compareTo(AccountKey other) {
      return ORDER.compare(this, other);
    }

    AccountRef toRef() {
      return AccountRef.of(institutionId, accountReference);
    }
  }

  /**
   * Validates and posts an immutable balanced journal entry, updating materialized account balances
   * in the same PostgreSQL transaction. Idempotent by {@code (simulationRunId, idempotencyKey)},
   * including under concurrent submissions racing on the same key.
   */
  public JournalEntryView postEntry(PostJournalCommand command) {
    Objects.requireNonNull(command, "command must not be null");
    String runId = normalizeRunId(command.simulationRunId());
    Instant now = Instant.now(wallClock);
    Instant virtualTs =
        command.virtualTimestamp() != null ? command.virtualTimestamp() : currentVirtualTime(now);

    List<JournalPosting> domainPostings = buildDomainPostings(command.postings());
    JournalEntry domainEntry =
        new JournalEntry(
            UUID.randomUUID().toString(),
            runId,
            command.transactionId(),
            command.idempotencyKey(),
            command.entryType(),
            command.reversesEntryId(),
            command.scenarioSeed(),
            virtualTs,
            command.description() != null ? command.description() : "",
            Provenance.SYNTHETIC,
            domainPostings);

    try {
      return transactionOperations.execute(status -> postEntryInTx(domainEntry, now));
    } catch (DataIntegrityViolationException ex) {
      return journalEntryRepository
          .findBySimulationRunIdAndIdempotencyKey(runId, domainEntry.idempotencyKey())
          .map(existing -> handleIdempotentReplay(existing, domainEntry))
          .orElseThrow(() -> ex);
    }
  }

  private JournalEntryView postEntryInTx(JournalEntry domainEntry, Instant now) {
    Optional<JournalEntryEntity> existingOpt =
        journalEntryRepository.findBySimulationRunIdAndIdempotencyKey(
            domainEntry.simulationRunId(), domainEntry.idempotencyKey());
    if (existingOpt.isPresent()) {
      return handleIdempotentReplay(existingOpt.get(), domainEntry);
    }

    Set<AccountKey> accountKeys = collectSortedKeys(domainEntry.postings());
    Map<AccountKey, AccountEntity> lockedAccounts =
        ensureAndLockAccounts(domainEntry.simulationRunId(), accountKeys, now);
    return persistBalancedEntry(domainEntry, lockedAccounts, now);
  }

  /**
   * Establishes opening balances for a simulation run using a balanced {@link
   * JournalEntryType#OPENING} entry credited to each account and debited against {@link
   * #FIXTURE_EQUITY}.
   */
  public JournalEntryView postOpeningBalances(
      String simulationRunId,
      String idempotencyKey,
      Instant virtualTimestamp,
      Long scenarioSeed,
      List<OpeningBalanceAllocation> allocations) {
    Objects.requireNonNull(allocations, "allocations must not be null");
    if (allocations.isEmpty()) {
      throw new IllegalArgumentException("opening balance allocations must not be empty");
    }

    Map<String, BigDecimal> currencyTotals = new LinkedHashMap<>();
    List<PostingLine> lines = new ArrayList<>(allocations.size() + 2);
    for (OpeningBalanceAllocation allocation : allocations) {
      Objects.requireNonNull(allocation, "allocation must not be null");
      Objects.requireNonNull(allocation.account(), "allocation.account must not be null");
      Objects.requireNonNull(allocation.money(), "allocation.money must not be null");
      if (allocation.money().amount().signum() <= 0) {
        throw new IllegalArgumentException(
            "opening balance must be strictly positive: " + allocation.money().amount());
      }
      lines.add(new PostingLine(allocation.account(), PostingDirection.CREDIT, allocation.money()));
      currencyTotals.merge(
          allocation.money().currency(),
          LedgerInvariants.normalize(allocation.money().amount()),
          BigDecimal::add);
    }

    for (Map.Entry<String, BigDecimal> total : currencyTotals.entrySet()) {
      lines.add(
          new PostingLine(
              FIXTURE_EQUITY,
              PostingDirection.DEBIT,
              new Money(LedgerInvariants.normalize(total.getValue()), total.getKey())));
    }

    String runId = normalizeRunId(simulationRunId);
    return postEntry(
        new PostJournalCommand(
            runId,
            "opening-" + runId,
            idempotencyKey,
            JournalEntryType.OPENING,
            null,
            scenarioSeed,
            virtualTimestamp,
            "Opening balances against FIXTURE_EQUITY for run " + runId,
            lines));
  }

  /**
   * Appends a new offsetting {@link JournalEntryType#REVERSAL} or {@link
   * JournalEntryType#ADJUSTMENT} entry without modifying historical rows.
   */
  @Transactional
  public JournalEntryView reverseEntry(
      String originalEntryId,
      String reversalIdempotencyKey,
      JournalEntryType reversalType,
      Instant virtualTimestamp,
      String description) {
    if (reversalType != JournalEntryType.REVERSAL && reversalType != JournalEntryType.ADJUSTMENT) {
      throw new IllegalArgumentException(
          "reversalType must be REVERSAL or ADJUSTMENT: " + reversalType);
    }
    JournalEntryEntity original =
        journalEntryRepository
            .findById(originalEntryId)
            .orElseThrow(() -> new JournalEntryNotFoundException(originalEntryId));

    List<JournalPostingEntity> origPostings =
        journalPostingRepository.findByJournalEntryIdOrderBySequenceNumAsc(originalEntryId);
    Map<String, AccountEntity> accountsById = loadAccountsByIds(origPostings);

    List<PostingLine> invertedLines = new ArrayList<>(origPostings.size());
    for (JournalPostingEntity p : origPostings) {
      AccountEntity acc = accountsById.get(p.getAccountId());
      invertedLines.add(
          new PostingLine(
              AccountRef.of(acc.getInstitutionId(), acc.getAccountReference()),
              p.getDirection().opposite(),
              new Money(p.getAmount(), p.getCurrency())));
    }

    return postEntry(
        new PostJournalCommand(
            original.getSimulationRunId(),
            original.getTransactionId(),
            reversalIdempotencyKey,
            reversalType,
            original.getId(),
            original.getScenarioSeed(),
            virtualTimestamp,
            description != null ? description : "Reversal of entry " + original.getId(),
            invertedLines));
  }

  /** Places an authorization hold, increasing {@code reservedBalance} without changing settled. */
  @Transactional
  public AccountBalanceView placeHold(String simulationRunId, AccountRef account, Money amount) {
    Objects.requireNonNull(account, "account must not be null");
    Objects.requireNonNull(amount, "amount must not be null");
    if (amount.amount().signum() <= 0) {
      throw new IllegalArgumentException("hold amount must be strictly positive");
    }
    String runId = normalizeRunId(simulationRunId);
    Instant now = Instant.now(wallClock);

    AccountEntity entity =
        accountRepository
            .findForUpdate(
                runId, account.institutionId(), account.accountReference(), amount.currency())
            .orElseThrow(
                () ->
                    new InsufficientAvailableBalanceException(
                        account, amount.currency(), LedgerInvariants.ZERO, amount.amount()));

    BigDecimal available = entity.availableBalance();
    BigDecimal requested = LedgerInvariants.normalize(amount.amount());
    if (available.compareTo(requested) < 0) {
      throw new InsufficientAvailableBalanceException(
          account, amount.currency(), available, requested);
    }

    entity.reserve(requested, now);
    AccountEntity saved = accountRepository.save(entity);
    saved.toDomain().assertConservation();
    return toAccountView(saved);
  }

  /**
   * Verifies that an account with an active authorization hold has enough available balance ({@code
   * settled - reserved >= amount}) to cover a customer debit before external dispatch. Accounts
   * without active holds, unseeded accounts, and system/clearing accounts are left untouched.
   */
  @Transactional
  public void assertHoldSafeForDebit(String simulationRunId, AccountRef account, Money amount) {
    Objects.requireNonNull(account, "account must not be null");
    Objects.requireNonNull(amount, "amount must not be null");
    if (isSystemAccount(account) || amount.amount().signum() <= 0) {
      return;
    }
    String runId = normalizeRunId(simulationRunId);
    Optional<AccountEntity> opt =
        accountRepository.findForUpdate(
            runId, account.institutionId(), account.accountReference(), amount.currency());
    if (opt.isEmpty()) {
      return;
    }
    AccountEntity entity = opt.get();
    BigDecimal requested = LedgerInvariants.normalize(amount.amount());
    if (entity.getReservedBalance().signum() > 0
        && entity.availableBalance().compareTo(requested) < 0) {
      throw new InsufficientAvailableBalanceException(
          account, amount.currency(), entity.availableBalance(), requested);
    }
  }

  private static boolean isSystemAccount(AccountRef account) {
    return FIXTURE_EQUITY_INSTITUTION.equals(account.institutionId())
        || CLEARING_INSTITUTION.equals(account.institutionId());
  }

  /** Releases reserved funds back into available balance without changing settled balance. */
  @Transactional
  public AccountBalanceView releaseHold(String simulationRunId, AccountRef account, Money amount) {
    Objects.requireNonNull(account, "account must not be null");
    Objects.requireNonNull(amount, "amount must not be null");
    if (amount.amount().signum() <= 0) {
      throw new IllegalArgumentException("release amount must be strictly positive");
    }
    String runId = normalizeRunId(simulationRunId);
    Instant now = Instant.now(wallClock);

    AccountEntity entity =
        accountRepository
            .findForUpdate(
                runId, account.institutionId(), account.accountReference(), amount.currency())
            .orElseThrow(() -> new AccountNotFoundException(runId, account, amount.currency()));

    BigDecimal requested = LedgerInvariants.normalize(amount.amount());
    if (entity.getReservedBalance().compareTo(requested) < 0) {
      throw new InsufficientReservedBalanceException(
          account, amount.currency(), entity.getReservedBalance(), requested);
    }

    entity.releaseReservation(requested, now);
    AccountEntity saved = accountRepository.save(entity);
    saved.toDomain().assertConservation();
    return toAccountView(saved);
  }

  /**
   * Captures a previously placed hold into a balanced {@link JournalEntryType#HOLD_CAPTURE} entry
   * while releasing {@code captureAmount + releaseRemainder} from {@code source.reservedBalance}.
   */
  @Transactional
  public JournalEntryView captureHold(
      String simulationRunId,
      AccountRef source,
      AccountRef destination,
      Money captureAmount,
      Money releaseRemainder,
      String transactionId,
      String idempotencyKey,
      Instant virtualTimestamp,
      String description) {
    Objects.requireNonNull(source, "source must not be null");
    Objects.requireNonNull(destination, "destination must not be null");
    Objects.requireNonNull(captureAmount, "captureAmount must not be null");
    if (captureAmount.amount().signum() <= 0) {
      throw new IllegalArgumentException("captureAmount must be strictly positive");
    }

    BigDecimal releaseAmt = LedgerInvariants.ZERO;
    if (releaseRemainder != null) {
      if (!releaseRemainder.currency().equals(captureAmount.currency())) {
        throw new IllegalArgumentException(
            "releaseRemainder currency mismatch: "
                + releaseRemainder.currency()
                + " vs "
                + captureAmount.currency());
      }
      releaseAmt = LedgerInvariants.normalize(releaseRemainder.amount());
    }
    BigDecimal totalReservedToConsume =
        LedgerInvariants.normalize(captureAmount.amount().add(releaseAmt));

    String runId = normalizeRunId(simulationRunId);
    Instant now = Instant.now(wallClock);
    Instant virtualTs = virtualTimestamp != null ? virtualTimestamp : currentVirtualTime(now);

    List<JournalPosting> domainPostings =
        buildDomainPostings(
            List.of(
                new PostingLine(source, PostingDirection.DEBIT, captureAmount),
                new PostingLine(destination, PostingDirection.CREDIT, captureAmount)));
    JournalEntry domainEntry =
        new JournalEntry(
            UUID.randomUUID().toString(),
            runId,
            transactionId,
            idempotencyKey,
            JournalEntryType.HOLD_CAPTURE,
            null,
            null,
            virtualTs,
            description != null ? description : "Hold capture for " + transactionId,
            Provenance.SYNTHETIC,
            domainPostings);

    Optional<JournalEntryEntity> existingOpt =
        journalEntryRepository.findBySimulationRunIdAndIdempotencyKey(runId, idempotencyKey);
    if (existingOpt.isPresent()) {
      return handleIdempotentReplay(existingOpt.get(), domainEntry);
    }

    AccountKey sourceKey =
        new AccountKey(source.institutionId(), source.accountReference(), captureAmount.currency());
    AccountKey destKey =
        new AccountKey(
            destination.institutionId(), destination.accountReference(), captureAmount.currency());

    TreeSet<AccountKey> lockKeys = new TreeSet<>();
    lockKeys.add(sourceKey);
    lockKeys.add(destKey);

    accountRepository.insertIfAbsent(
        UUID.randomUUID().toString(),
        runId,
        destKey.institutionId(),
        destKey.accountReference(),
        destKey.currency(),
        now);

    Map<AccountKey, AccountEntity> locked = new LinkedHashMap<>();
    for (AccountKey key : lockKeys) {
      Optional<AccountEntity> entityOpt =
          accountRepository.findForUpdate(
              runId, key.institutionId(), key.accountReference(), key.currency());
      if (entityOpt.isEmpty()) {
        if (key.equals(sourceKey)) {
          throw new AccountNotFoundException(runId, source, captureAmount.currency());
        }
        throw new IllegalStateException("Expected destination account missing after insert");
      }
      locked.put(key, entityOpt.get());
    }

    AccountEntity sourceEntity = locked.get(sourceKey);
    if (sourceEntity.getReservedBalance().compareTo(totalReservedToConsume) < 0) {
      throw new InsufficientReservedBalanceException(
          source,
          captureAmount.currency(),
          sourceEntity.getReservedBalance(),
          totalReservedToConsume);
    }
    sourceEntity.releaseReservation(totalReservedToConsume, now);

    return persistBalancedEntry(domainEntry, locked, now);
  }

  @Transactional(readOnly = true)
  public Optional<AccountBalanceView> findAccountBalance(
      String simulationRunId, AccountRef account, String currency) {
    String runId = normalizeRunId(simulationRunId);
    return accountRepository
        .findBySimulationRunIdAndInstitutionIdAndAccountReferenceAndCurrency(
            runId, account.institutionId(), account.accountReference(), currency)
        .map(LedgerService::toAccountView);
  }

  @Transactional(readOnly = true)
  public List<AccountBalanceView> listAccountBalances(String simulationRunId) {
    String runId = normalizeRunId(simulationRunId);
    return accountRepository
        .findBySimulationRunIdOrderByInstitutionIdAscAccountReferenceAscCurrencyAsc(runId)
        .stream()
        .map(LedgerService::toAccountView)
        .toList();
  }

  @Transactional(readOnly = true)
  public Optional<JournalEntryView> findEntryById(String entryId) {
    return journalEntryRepository.findById(entryId).map(this::loadEntryView);
  }

  @Transactional(readOnly = true)
  public List<JournalEntryView> listEntriesForTransaction(
      String simulationRunId, String transactionId) {
    String runId = normalizeRunId(simulationRunId);
    List<JournalEntryEntity> entries =
        journalEntryRepository.findBySimulationRunIdAndTransactionIdOrderByCreatedAtAsc(
            runId, transactionId);
    if (entries.isEmpty()) {
      return List.of();
    }
    List<String> entryIds = entries.stream().map(JournalEntryEntity::getId).toList();
    List<JournalPostingEntity> postings =
        journalPostingRepository.findByJournalEntryIdInOrderByJournalEntryIdAscSequenceNumAsc(
            entryIds);
    Map<String, AccountEntity> accountsById = loadAccountsByIds(postings);
    Map<String, List<JournalPostingEntity>> postingsByEntry =
        postings.stream().collect(Collectors.groupingBy(JournalPostingEntity::getJournalEntryId));
    return entries.stream()
        .map(
            entry ->
                toEntryView(
                    entry, postingsByEntry.getOrDefault(entry.getId(), List.of()), accountsById))
        .toList();
  }

  /**
   * Audits materialized account projections in a run against {@code SUM(CREDIT) - SUM(DEBIT)} over
   * append-only {@code journal_postings} plus the {@code available + reserved == settled}
   * invariant.
   */
  @Transactional(readOnly = true)
  public LedgerAuditReport auditRunBalances(String simulationRunId) {
    String runId = normalizeRunId(simulationRunId);
    List<AccountEntity> accounts =
        accountRepository
            .findBySimulationRunIdOrderByInstitutionIdAscAccountReferenceAscCurrencyAsc(runId);
    Map<String, BigDecimal> aggregatedByAccount = new LinkedHashMap<>();
    for (AccountPostingAggregate agg : journalPostingRepository.aggregateBalancesByRunId(runId)) {
      aggregatedByAccount.put(
          agg.getAccountId(), LedgerInvariants.normalize(agg.getComputedBalance()));
    }

    List<AuditDiscrepancy> discrepancies = new ArrayList<>();
    for (AccountEntity account : accounts) {
      BigDecimal expected =
          aggregatedByAccount.getOrDefault(account.getId(), LedgerInvariants.ZERO);
      BigDecimal actual = account.getSettledBalance();
      account.toDomain().assertConservation();
      if (actual.compareTo(expected) != 0) {
        discrepancies.add(
            new AuditDiscrepancy(
                account.getId(),
                AccountRef.of(account.getInstitutionId(), account.getAccountReference()),
                account.getCurrency(),
                actual,
                expected));
      }
    }

    return new LedgerAuditReport(
        runId, accounts.size(), discrepancies.isEmpty(), List.copyOf(discrepancies));
  }

  private List<JournalPosting> buildDomainPostings(List<PostingLine> lines) {
    Objects.requireNonNull(lines, "postings must not be null");
    List<JournalPosting> result = new ArrayList<>(lines.size());
    int seq = 1;
    for (PostingLine line : lines) {
      Objects.requireNonNull(line, "posting line must not be null");
      result.add(
          new JournalPosting(
              UUID.randomUUID().toString(), line.account(), line.direction(), line.money(), seq++));
    }
    return result;
  }

  private Set<AccountKey> collectSortedKeys(List<JournalPosting> postings) {
    TreeSet<AccountKey> keys = new TreeSet<>();
    for (JournalPosting posting : postings) {
      keys.add(
          new AccountKey(
              posting.account().institutionId(),
              posting.account().accountReference(),
              posting.money().currency()));
    }
    return keys;
  }

  private Map<AccountKey, AccountEntity> ensureAndLockAccounts(
      String runId, Set<AccountKey> sortedKeys, Instant now) {
    if (jdbcTemplate != null && sortedKeys.size() > 1) {
      batchInsertAccountsIfAbsent(runId, sortedKeys, now);
      List<String> lockedIds = lockRequestedAccountIds(runId, sortedKeys);
      Map<AccountKey, AccountEntity> existingByKey = new LinkedHashMap<>();
      for (AccountEntity entity : accountRepository.findAllById(lockedIds)) {
        existingByKey.put(
            new AccountKey(
                entity.getInstitutionId(), entity.getAccountReference(), entity.getCurrency()),
            entity);
      }
      Map<AccountKey, AccountEntity> locked = new LinkedHashMap<>(sortedKeys.size());
      for (AccountKey key : sortedKeys) {
        AccountEntity entity = existingByKey.get(key);
        if (entity == null) {
          throw new IllegalStateException(
              "Account missing after batch insertIfAbsent: " + key.toRef());
        }
        locked.put(key, entity);
      }
      return locked;
    }

    for (AccountKey key : sortedKeys) {
      accountRepository.insertIfAbsent(
          UUID.randomUUID().toString(),
          runId,
          key.institutionId(),
          key.accountReference(),
          key.currency(),
          now);
    }
    Map<AccountKey, AccountEntity> locked = new LinkedHashMap<>();
    for (AccountKey key : sortedKeys) {
      AccountEntity entity =
          accountRepository
              .findForUpdate(runId, key.institutionId(), key.accountReference(), key.currency())
              .orElseThrow(
                  () ->
                      new IllegalStateException(
                          "Account missing after insertIfAbsent: " + key.toRef()));
      locked.put(key, entity);
    }
    return locked;
  }

  private List<String> lockRequestedAccountIds(String runId, Set<AccountKey> sortedKeys) {
    int count = sortedKeys.size();
    String[] insts = new String[count];
    String[] refs = new String[count];
    String[] curs = new String[count];
    int idx = 0;
    for (AccountKey key : sortedKeys) {
      insts[idx] = key.institutionId();
      refs[idx] = key.accountReference();
      curs[idx] = key.currency();
      idx++;
    }
    return jdbcTemplate.query(
        con -> {
          PreparedStatement ps =
              con.prepareStatement(
                  "SELECT a.id FROM accounts a"
                      + " JOIN unnest(?::text[], ?::text[], ?::text[]) AS k(inst, ref, cur)"
                      + "   ON a.simulation_run_id = ?"
                      + "  AND a.institution_id = k.inst"
                      + "  AND a.account_reference = k.ref"
                      + "  AND a.currency = k.cur"
                      + " ORDER BY a.institution_id ASC, a.account_reference ASC, a.currency ASC"
                      + " FOR UPDATE OF a");
          ps.setArray(1, con.createArrayOf("text", insts));
          ps.setArray(2, con.createArrayOf("text", refs));
          ps.setArray(3, con.createArrayOf("text", curs));
          ps.setString(4, runId);
          return ps;
        },
        (rs, rowNum) -> rs.getString(1));
  }

  private void batchInsertAccountsIfAbsent(String runId, Set<AccountKey> sortedKeys, Instant now) {
    int count = sortedKeys.size();
    String[] ids = new String[count];
    String[] insts = new String[count];
    String[] refs = new String[count];
    String[] curs = new String[count];
    int idx = 0;
    for (AccountKey key : sortedKeys) {
      ids[idx] = UUID.randomUUID().toString();
      insts[idx] = key.institutionId();
      refs[idx] = key.accountReference();
      curs[idx] = key.currency();
      idx++;
    }
    Timestamp ts = Timestamp.from(now);
    jdbcTemplate.update(
        con -> {
          PreparedStatement ps =
              con.prepareStatement(
                  "INSERT INTO accounts (id, simulation_run_id, institution_id, account_reference,"
                      + " currency, settled_balance, reserved_balance, provenance, version,"
                      + " created_at, updated_at) "
                      + "SELECT u.id, ?, u.inst, u.ref, u.cur, 0.00000000, 0.00000000,"
                      + " 'SYNTHETIC', 0, ?, ? "
                      + "FROM unnest(?::text[], ?::text[], ?::text[], ?::text[]) AS u(id, inst, ref, cur) "
                      + "ON CONFLICT (simulation_run_id, institution_id, account_reference, currency) DO NOTHING");
          ps.setString(1, runId);
          ps.setTimestamp(2, ts);
          ps.setTimestamp(3, ts);
          ps.setArray(4, con.createArrayOf("text", ids));
          ps.setArray(5, con.createArrayOf("text", insts));
          ps.setArray(6, con.createArrayOf("text", refs));
          ps.setArray(7, con.createArrayOf("text", curs));
          return ps;
        });
  }

  private JournalEntryView persistBalancedEntry(
      JournalEntry domainEntry, Map<AccountKey, AccountEntity> lockedAccounts, Instant now) {
    JournalEntryEntity entryEntity = JournalEntryEntity.from(domainEntry, now);
    journalEntryRepository.save(entryEntity);

    List<JournalPostingEntity> postingEntities = new ArrayList<>(domainEntry.postings().size());
    Map<String, AccountEntity> accountsById = new LinkedHashMap<>();
    for (JournalPosting posting : domainEntry.postings()) {
      AccountKey key =
          new AccountKey(
              posting.account().institutionId(),
              posting.account().accountReference(),
              posting.money().currency());
      AccountEntity accountEntity = lockedAccounts.get(key);
      if (posting.direction() == PostingDirection.DEBIT
          && domainEntry.entryType() != JournalEntryType.HOLD_CAPTURE
          && !isSystemAccount(posting.account())
          && accountEntity.getReservedBalance().signum() > 0) {
        BigDecimal postDebitAvailable =
            LedgerInvariants.normalize(
                accountEntity.availableBalance().subtract(posting.money().amount()));
        if (postDebitAvailable.signum() < 0) {
          throw new InsufficientAvailableBalanceException(
              posting.account(),
              posting.money().currency(),
              accountEntity.availableBalance(),
              posting.money().amount());
        }
      }
      accountEntity.applyPosting(posting.direction(), posting.money().amount(), now);
      accountsById.put(accountEntity.getId(), accountEntity);
      postingEntities.add(
          JournalPostingEntity.of(
              posting,
              domainEntry.simulationRunId(),
              entryEntity.getId(),
              accountEntity.getId(),
              now));
    }

    journalPostingRepository.saveAll(postingEntities);
    accountRepository.saveAll(lockedAccounts.values());
    for (AccountEntity accountEntity : lockedAccounts.values()) {
      accountEntity.toDomain().assertConservation();
    }
    return toEntryView(entryEntity, postingEntities, accountsById);
  }

  private JournalEntryView handleIdempotentReplay(
      JournalEntryEntity existing, JournalEntry incoming) {
    List<JournalPostingEntity> existingPostings =
        journalPostingRepository.findByJournalEntryIdOrderBySequenceNumAsc(existing.getId());
    Map<String, AccountEntity> accountsById = loadAccountsByIds(existingPostings);

    boolean matchesHeader =
        existing.getTransactionId().equals(incoming.transactionId())
            && existing.getEntryType() == incoming.entryType()
            && Objects.equals(existing.getReversesEntryId(), incoming.reversesEntryId())
            && existingPostings.size() == incoming.postings().size();

    if (matchesHeader) {
      boolean allLinesMatch = true;
      for (int i = 0; i < existingPostings.size(); i++) {
        JournalPostingEntity prev = existingPostings.get(i);
        JournalPosting next = incoming.postings().get(i);
        AccountEntity acc = accountsById.get(prev.getAccountId());
        if (acc == null
            || !acc.getInstitutionId().equals(next.account().institutionId())
            || !acc.getAccountReference().equals(next.account().accountReference())
            || prev.getDirection() != next.direction()
            || !prev.getCurrency().equals(next.money().currency())
            || prev.getAmount().compareTo(LedgerInvariants.normalize(next.money().amount())) != 0) {
          allLinesMatch = false;
          break;
        }
      }
      if (allLinesMatch) {
        return toEntryView(existing, existingPostings, accountsById);
      }
    }
    throw new DuplicateJournalIdempotencyException(
        existing.getSimulationRunId(), existing.getIdempotencyKey());
  }

  private JournalEntryView loadEntryView(JournalEntryEntity entry) {
    List<JournalPostingEntity> postings =
        journalPostingRepository.findByJournalEntryIdOrderBySequenceNumAsc(entry.getId());
    return toEntryView(entry, postings, loadAccountsByIds(postings));
  }

  private Map<String, AccountEntity> loadAccountsByIds(List<JournalPostingEntity> postings) {
    Set<String> accountIds =
        postings.stream().map(JournalPostingEntity::getAccountId).collect(Collectors.toSet());
    if (accountIds.isEmpty()) {
      return Map.of();
    }
    return accountRepository.findAllById(accountIds).stream()
        .collect(Collectors.toMap(AccountEntity::getId, Function.identity()));
  }

  private static AccountBalanceView toAccountView(AccountEntity entity) {
    return new AccountBalanceView(
        entity.getId(),
        entity.getSimulationRunId(),
        AccountRef.of(entity.getInstitutionId(), entity.getAccountReference()),
        entity.getCurrency(),
        entity.getSettledBalance(),
        entity.getReservedBalance(),
        entity.availableBalance(),
        entity.getProvenance());
  }

  private static JournalEntryView toEntryView(
      JournalEntryEntity entry,
      List<JournalPostingEntity> postings,
      Map<String, AccountEntity> accountsById) {
    List<JournalPostingView> views =
        postings.stream()
            .map(
                p -> {
                  AccountEntity acc = accountsById.get(p.getAccountId());
                  AccountRef ref =
                      acc != null
                          ? AccountRef.of(acc.getInstitutionId(), acc.getAccountReference())
                          : AccountRef.of("UNKNOWN", p.getAccountId());
                  return new JournalPostingView(
                      p.getId(),
                      p.getAccountId(),
                      ref,
                      p.getDirection(),
                      p.getAmount(),
                      p.getCurrency(),
                      p.getSequenceNum());
                })
            .toList();
    return new JournalEntryView(
        entry.getId(),
        entry.getSimulationRunId(),
        entry.getTransactionId(),
        entry.getIdempotencyKey(),
        entry.getEntryType(),
        entry.getReversesEntryId(),
        entry.getScenarioSeed(),
        entry.getVirtualTimestamp(),
        entry.getCreatedAt(),
        entry.getDescription(),
        entry.getProvenance(),
        views);
  }

  private Instant currentVirtualTime(Instant fallback) {
    return virtualClock != null ? virtualClock.now() : fallback;
  }

  private static String normalizeRunId(String runId) {
    return runId != null && !runId.isBlank() ? runId : LedgerInvariants.DEFAULT_SIMULATION_RUN_ID;
  }
}
