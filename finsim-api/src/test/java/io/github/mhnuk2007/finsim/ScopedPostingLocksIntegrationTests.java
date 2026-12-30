package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class ScopedPostingLocksIntegrationTests {

  private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_locks")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private LedgerService ledgerService;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  @DisplayName(
      "Issue #376: posting completes while an unrelated account remains locked, and blocks on a shared locked account")
  void doesNotBlockOnUnrelatedLockedAccountAndBlocksOnSharedAccount() throws Exception {
    String runId = "run-376-iso-" + UUID.randomUUID();
    AccountRef a = AccountRef.of("bank-a", "A-1");
    AccountRef b = AccountRef.of("bank-b", "B-1");
    AccountRef unrelated = AccountRef.of("bank-z", "UNRELATED-1");

    ledgerService.postOpeningBalances(
        runId,
        "opening-" + runId,
        T0,
        null,
        List.of(
            new OpeningBalanceAllocation(a, Money.of("100.00", "USD")),
            new OpeningBalanceAllocation(b, Money.of("100.00", "USD")),
            new OpeningBalanceAllocation(unrelated, Money.of("100.00", "USD"))));

    CountDownLatch unrelatedLockHeld = new CountDownLatch(1);
    CountDownLatch releaseUnrelated = new CountDownLatch(1);
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> unrelatedHolder =
          pool.submit(
              () ->
                  tx.executeWithoutResult(
                      status -> {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM accounts WHERE simulation_run_id = ? AND institution_id = ? AND account_reference = ? FOR UPDATE",
                            String.class,
                            runId,
                            unrelated.institutionId(),
                            unrelated.accountReference());
                        unrelatedLockHeld.countDown();
                        try {
                          releaseUnrelated.await();
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                        }
                      }));

      assertThat(unrelatedLockHeld.await(5, TimeUnit.SECONDS)).isTrue();

      // Worker posts A -> B with a tight lock_timeout while unrelated remains explicitly locked.
      Future<?> disjointPost =
          pool.submit(
              () ->
                  tx.executeWithoutResult(
                      status -> {
                        jdbcTemplate.execute("SET LOCAL lock_timeout = '500ms'");
                        ledgerService.postEntry(
                            new PostJournalCommand(
                                runId,
                                "tx-376-disjoint-" + UUID.randomUUID(),
                                "idem-376-disjoint-" + UUID.randomUUID(),
                                JournalEntryType.STANDARD,
                                null,
                                null,
                                T0,
                                "Disjoint transfer",
                                List.of(
                                    new PostingLine(
                                        a, PostingDirection.DEBIT, Money.of("25.00", "USD")),
                                    new PostingLine(
                                        b, PostingDirection.CREDIT, Money.of("25.00", "USD")))));
                      }));

      // Must complete before releaseUnrelated is counted down.
      disjointPost.get(2, TimeUnit.SECONDS);
      assertThat(unrelatedHolder.isDone()).isFalse();

      releaseUnrelated.countDown();
      unrelatedHolder.get(5, TimeUnit.SECONDS);
    } finally {
      releaseUnrelated.countDown();
      pool.shutdownNow();
    }

    // Shared-account control: locking participating account A must block / hit lock_timeout.
    CountDownLatch sharedLockHeld = new CountDownLatch(1);
    CountDownLatch releaseShared = new CountDownLatch(1);
    ExecutorService controlPool = Executors.newSingleThreadExecutor();
    try {
      Future<?> sharedHolder =
          controlPool.submit(
              () ->
                  tx.executeWithoutResult(
                      status -> {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM accounts WHERE simulation_run_id = ? AND institution_id = ? AND account_reference = ? FOR UPDATE",
                            String.class,
                            runId,
                            a.institutionId(),
                            a.accountReference());
                        sharedLockHeld.countDown();
                        try {
                          releaseShared.await();
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                        }
                      }));

      assertThat(sharedLockHeld.await(5, TimeUnit.SECONDS)).isTrue();

      String blockedTxId = "tx-376-shared-blocked-" + UUID.randomUUID();
      assertThatThrownBy(
              () ->
                  tx.executeWithoutResult(
                      status -> {
                        jdbcTemplate.execute("SET LOCAL lock_timeout = '300ms'");
                        ledgerService.postEntry(
                            new PostJournalCommand(
                                runId,
                                blockedTxId,
                                "idem-" + blockedTxId,
                                JournalEntryType.STANDARD,
                                null,
                                null,
                                T0,
                                "Blocked shared transfer",
                                List.of(
                                    new PostingLine(
                                        a, PostingDirection.DEBIT, Money.of("10.00", "USD")),
                                    new PostingLine(
                                        b, PostingDirection.CREDIT, Money.of("10.00", "USD")))));
                      }))
          .isInstanceOf(DataAccessException.class)
          .satisfies(
              ex -> {
                Throwable cause = ex;
                String sqlState = null;
                while (cause != null) {
                  if (cause instanceof java.sql.SQLException sqlEx) {
                    sqlState = sqlEx.getSQLState();
                    break;
                  }
                  cause = cause.getCause();
                }
                assertThat(sqlState).isEqualTo("55P03");
              });

      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM journal_entries WHERE simulation_run_id = ? AND transaction_id = ?",
                  Long.class,
                  runId,
                  blockedTxId))
          .isZero();
      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM journal_postings jp JOIN journal_entries je ON je.id = jp.journal_entry_id"
                      + " WHERE je.simulation_run_id = ? AND je.transaction_id = ?",
                  Long.class,
                  runId,
                  blockedTxId))
          .isZero();

      releaseShared.countDown();
      sharedHolder.get(5, TimeUnit.SECONDS);
    } finally {
      releaseShared.countDown();
      controlPool.shutdownNow();
    }

    // After release, the transfer succeeds cleanly.
    ledgerService.postEntry(
        new PostJournalCommand(
            runId,
            "tx-376-shared-ok-" + UUID.randomUUID(),
            "idem-376-shared-ok-" + UUID.randomUUID(),
            JournalEntryType.STANDARD,
            null,
            null,
            T0,
            "Shared transfer after release",
            List.of(
                new PostingLine(a, PostingDirection.DEBIT, Money.of("10.00", "USD")),
                new PostingLine(b, PostingDirection.CREDIT, Money.of("10.00", "USD")))));

    assertThat(ledgerService.findAccountBalance(runId, a, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo("65.00");
    assertThat(ledgerService.findAccountBalance(runId, b, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo("135.00");
    assertThat(
            ledgerService
                .findAccountBalance(runId, unrelated, "USD")
                .orElseThrow()
                .settledBalance())
        .isEqualByComparingTo("100.00");
  }

  @Test
  @DisplayName(
      "Issue #376: concurrent first-use inserts and reversed account-order transfers lose zero postings and create no duplicate accounts")
  void concurrentFirstUseAndReversedOrderConserveBalances() throws Exception {
    String runId = "run-376-race-" + UUID.randomUUID();
    AccountRef a = AccountRef.of("bank-a", "RACE-1");
    AccountRef b = AccountRef.of("bank-b", "RACE-2");

    int pairs = 6;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(4);
    try {
      List<Callable<Void>> tasks = new ArrayList<>();
      for (int i = 0; i < pairs; i++) {
        final int idx = i;
        tasks.add(
            () -> {
              start.await();
              ledgerService.postEntry(
                  new PostJournalCommand(
                      runId,
                      "tx-376-ab-" + idx,
                      "idem-376-ab-" + idx,
                      JournalEntryType.STANDARD,
                      null,
                      null,
                      T0,
                      "A->B",
                      List.of(
                          new PostingLine(a, PostingDirection.DEBIT, Money.of("10.00", "USD")),
                          new PostingLine(b, PostingDirection.CREDIT, Money.of("10.00", "USD")))));
              return null;
            });
        tasks.add(
            () -> {
              start.await();
              ledgerService.postEntry(
                  new PostJournalCommand(
                      runId,
                      "tx-376-ba-" + idx,
                      "idem-376-ba-" + idx,
                      JournalEntryType.STANDARD,
                      null,
                      null,
                      T0,
                      "B->A",
                      List.of(
                          new PostingLine(b, PostingDirection.DEBIT, Money.of("10.00", "USD")),
                          new PostingLine(a, PostingDirection.CREDIT, Money.of("10.00", "USD")))));
              return null;
            });
      }
      List<Future<Void>> futures = new ArrayList<>();
      for (Callable<Void> task : tasks) {
        futures.add(pool.submit(task));
      }
      start.countDown();
      for (Future<Void> f : futures) {
        f.get(15, TimeUnit.SECONDS);
      }
    } finally {
      pool.shutdownNow();
    }

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts WHERE simulation_run_id = ?", Long.class, runId))
        .isEqualTo(2L);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_entries WHERE simulation_run_id = ?",
                Long.class,
                runId))
        .isEqualTo(12L);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_postings WHERE simulation_run_id = ?",
                Long.class,
                runId))
        .isEqualTo(24L);

    // Every submitted transaction_id appears exactly once with exactly 2 posting lines.
    for (int i = 0; i < pairs; i++) {
      for (String expectedTxId : List.of("tx-376-ab-" + i, "tx-376-ba-" + i)) {
        assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM journal_entries WHERE simulation_run_id = ? AND transaction_id = ?",
                    Long.class,
                    runId,
                    expectedTxId))
            .isEqualTo(1L);
        assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM journal_postings jp JOIN journal_entries je ON je.id = jp.journal_entry_id"
                        + " WHERE je.simulation_run_id = ? AND je.transaction_id = ?",
                    Long.class,
                    runId,
                    expectedTxId))
            .isEqualTo(2L);
      }
    }

    for (AccountRef acc : List.of(a, b)) {
      BigDecimal debits =
          jdbcTemplate.queryForObject(
              "SELECT SUM(jp.amount) FROM journal_postings jp JOIN accounts ac ON ac.id = jp.account_id"
                  + " WHERE jp.simulation_run_id = ? AND ac.institution_id = ? AND ac.account_reference = ? AND jp.direction = 'DEBIT'",
              BigDecimal.class,
              runId,
              acc.institutionId(),
              acc.accountReference());
      BigDecimal credits =
          jdbcTemplate.queryForObject(
              "SELECT SUM(jp.amount) FROM journal_postings jp JOIN accounts ac ON ac.id = jp.account_id"
                  + " WHERE jp.simulation_run_id = ? AND ac.institution_id = ? AND ac.account_reference = ? AND jp.direction = 'CREDIT'",
              BigDecimal.class,
              runId,
              acc.institutionId(),
              acc.accountReference());
      assertThat(debits).isEqualByComparingTo("60.00");
      assertThat(credits).isEqualByComparingTo("60.00");
      assertThat(ledgerService.findAccountBalance(runId, acc, "USD").orElseThrow().settledBalance())
          .isEqualByComparingTo(BigDecimal.ZERO);
    }
    assertThat(ledgerService.auditRunBalances(runId).balancedAcrossAllAccounts()).isTrue();
  }
}
