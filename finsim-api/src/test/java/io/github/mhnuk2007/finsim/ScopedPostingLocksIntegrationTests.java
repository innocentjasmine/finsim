package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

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
      "Issue #376: posting locks only touched accounts and does not block on an unrelated locked account")
  void doesNotBlockOnUnrelatedLockedAccount() throws Exception {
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

    CountDownLatch lockHeld = new CountDownLatch(1);
    CountDownLatch releaseLock = new CountDownLatch(1);
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<?> holder =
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
                        lockHeld.countDown();
                        try {
                          releaseLock.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                        }
                      }));

      assertThat(lockHeld.await(5, TimeUnit.SECONDS)).isTrue();

      // Posting between A and B must complete immediately even though UNRELATED is FOR UPDATE.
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
                  new PostingLine(a, PostingDirection.DEBIT, Money.of("25.00", "USD")),
                  new PostingLine(b, PostingDirection.CREDIT, Money.of("25.00", "USD")))));

      releaseLock.countDown();
      holder.get(5, TimeUnit.SECONDS);
    } finally {
      releaseLock.countDown();
      pool.shutdownNow();
    }

    assertThat(ledgerService.findAccountBalance(runId, a, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo("75.00");
    assertThat(ledgerService.findAccountBalance(runId, b, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo("125.00");
    assertThat(
            ledgerService
                .findAccountBalance(runId, unrelated, "USD")
                .orElseThrow()
                .settledBalance())
        .isEqualByComparingTo("100.00");
  }

  @Test
  @DisplayName(
      "Issue #376: concurrent first-use inserts and reversed account-order transfers conserve exact balances")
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

    assertThat(ledgerService.findAccountBalance(runId, a, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(ledgerService.findAccountBalance(runId, b, "USD").orElseThrow().settledBalance())
        .isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(ledgerService.auditRunBalances(runId).balancedAcrossAllAccounts()).isTrue();
  }
}
