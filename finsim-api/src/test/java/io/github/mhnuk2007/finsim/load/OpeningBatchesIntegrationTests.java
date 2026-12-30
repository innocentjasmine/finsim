package io.github.mhnuk2007.finsim.load;

import static io.github.mhnuk2007.finsim.core.PostingDirection.CREDIT;
import static io.github.mhnuk2007.finsim.core.PostingDirection.DEBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.mhnuk2007.finsim.TestcontainersConfiguration;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationBusyException;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties.BaselineBalanceProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OpeningBatchesIntegrationTests {
  @Autowired ApplicationContext app;
  @Autowired LedgerService ledger;
  @Autowired SimulationCoordinator coordinator;
  @Autowired JdbcTemplate sql;
  @Autowired SimulationLifecycleService sandbox;

  @AfterEach
  void restoreSandbox() {
    sandbox.resetToBaseline();
  }

  private static final List<BaselineBalanceProperty> FIXTURE =
      List.of(
          new BaselineBalanceProperty("bank-a", "A", "10", "USD"),
          new BaselineBalanceProperty("bank-a", "B", "3", "EUR"),
          new BaselineBalanceProperty("bank-a", "C", "7", "USD"),
          new BaselineBalanceProperty("bank-a", "D", "5", "EUR"),
          new BaselineBalanceProperty("bank-a", "E", "6", "USD"));

  @Test
  void repeatedRestoreRebuildsSignedBalancesHoldsAndEquityInIndependentRuns() {
    var service = LifecycleLoad.service(app, FIXTURE, 2);
    var source = service.resetToBaseline().simulationRunId();
    assertKeys(source, "opening-");
    // Negative in the first group, offset in the last group. Restore must reverse equity direction.
    var amount = Money.of("16", "USD");
    ledger.postEntry(
        new PostJournalCommand(
            source,
            "shift",
            "shift",
            JournalEntryType.STANDARD,
            null,
            null,
            Instant.EPOCH,
            "Synthetic cross-batch transfer",
            List.of(
                new PostingLine(AccountRef.of("bank-a", "A"), DEBIT, amount),
                new PostingLine(AccountRef.of("bank-a", "E"), CREDIT, amount))));
    ledger.placeHold(source, AccountRef.of("bank-a", "C"), Money.of("1.25", "USD"));
    var snapshot = service.captureSnapshot("mixed", null);
    var first = service.restoreSnapshot(snapshot.snapshotId()).simulationRunId();
    var second = service.restoreSnapshot(snapshot.snapshotId()).simulationRunId();
    assertThat(List.of(source, first, second)).doesNotHaveDuplicates();
    for (String run : List.of(source, first, second)) {
      if (!run.equals(source)) assertKeys(run, "restore-opening-");
      assertThat(ledger.auditRunBalances(run).balancedAcrossAllAccounts()).isTrue();
      assertThat(ledger.listAccountBalances(run)).hasSize(7);
      assertBalance(run, "A", "USD", "-6", "0");
      assertBalance(run, "B", "EUR", "3", "0");
      assertBalance(run, "C", "USD", "7", "1.25");
      assertBalance(run, "D", "EUR", "5", "0");
      assertBalance(run, "E", "USD", "22", "0");
      assertBalance(run, LedgerService.FIXTURE_EQUITY_ACCOUNT, "USD", "-23", "0");
      assertBalance(run, LedgerService.FIXTURE_EQUITY_ACCOUNT, "EUR", "-8", "0");
    }
  }

  private void assertKeys(String run, String prefix) {
    assertThat(
            sql.queryForList(
                """
        select idempotency_key from journal_entries
        where simulation_run_id=? and entry_type='OPENING' order by idempotency_key
        """,
                String.class,
                run))
        .containsExactly(
            prefix + run + "-batch-000", prefix + run + "-batch-001", prefix + run + "-batch-002");
    assertThat(
            sql.queryForObject(
                """
        select count(distinct created_xid::text) from journal_entries
        where simulation_run_id=? and entry_type='OPENING'
        """,
                Integer.class,
                run))
        .isOne();
  }

  private void assertBalance(
      String run, String ref, String currency, String settled, String reserved) {
    var row =
        sql.queryForMap(
            """
        select settled_balance,reserved_balance from accounts
        where simulation_run_id=? and account_reference=? and currency=?
        """,
            run,
            ref,
            currency);
    assertThat((BigDecimal) row.get("settled_balance")).isEqualByComparingTo(settled);
    assertThat((BigDecimal) row.get("reserved_balance")).isEqualByComparingTo(reserved);
  }

  @Test
  void invalidLastBatchRollsBackEarlierBatchesAndRunPointer() {
    String source = sandbox.resetToBaseline().simulationRunId();
    var bad = new ArrayList<>(FIXTURE);
    // PostgreSQL rejects the third batch at INSERT, after two successful postEntry calls.
    bad.set(4, new BaselineBalanceProperty("bank-a", "X".repeat(65), "6", "USD"));
    var service = LifecycleLoad.service(app, bad, 2);
    var before = counts();
    assertThatThrownBy(service::resetToBaseline)
        .isInstanceOf(DataAccessException.class)
        .hasStackTraceContaining("character varying(64)");
    assertThat(counts()).isEqualTo(before);
    assertThat(coordinator.status().activeRunId()).isEqualTo(source);
    assertThat(
            sql.queryForObject(
                "select active_run_id from simulation_state where lifecycle_status='ACTIVE'",
                String.class))
        .isEqualTo(source);
  }

  private List<Long> counts() {
    return sql.queryForObject(
        """
      select (select count(*) from accounts), (select count(*) from journal_entries),
             (select count(*) from journal_postings)
      """,
        (rs, row) -> List.of(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
  }

  @Test
  void concurrentBatchesSharingEquitySerializeWithoutLosingEitherOpening() throws Exception {
    var batches = new OpeningBatches(app, 2);
    var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
    String run = "test-" + UUID.randomUUID().toString().substring(0, 12);
    var allocations =
        FIXTURE.stream()
            .map(
                a ->
                    new OpeningBalanceAllocation(
                        AccountRef.of(a.institutionId(), a.accountReference()),
                        Money.of(a.amount(), a.currency())))
            .toList();
    var ready = new CompletableFuture<Integer>();
    var release = new CompletableFuture<Void>();
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first =
          pool.submit(
              () ->
                  tx.executeWithoutResult(
                      status -> {
                        batches.postOpeningBalances(run, "first", Instant.EPOCH, null, allocations);
                        ready.complete(
                            sql.queryForObject("select pg_backend_pid()", Integer.class));
                        release.orTimeout(20, TimeUnit.SECONDS).join();
                      }));
      try {
        int blocker = ready.get(10, TimeUnit.SECONDS);
        var next = new CompletableFuture<Integer>();
        var second =
            pool.submit(
                () ->
                    tx.executeWithoutResult(
                        status -> {
                          next.complete(
                              sql.queryForObject("select pg_backend_pid()", Integer.class));
                          batches.postOpeningBalances(
                              run, "second", Instant.EPOCH, null, allocations);
                        }));
        int waiter = next.get(5, TimeUnit.SECONDS);
        await()
            .atMost(5, TimeUnit.SECONDS)
            .until(
                () ->
                    sql.queryForObject(
                        "select ? = any(pg_blocking_pids(?))", Boolean.class, blocker, waiter));
        release.complete(null);
        first.get(10, TimeUnit.SECONDS);
        second.get(10, TimeUnit.SECONDS);
      } finally {
        release.complete(null);
      }
    }
    assertThat(ledger.auditRunBalances(run).balancedAcrossAllAccounts()).isTrue();
    assertThat(
            sql.queryForObject(
                "select count(*) from journal_entries where simulation_run_id=?",
                Integer.class,
                run))
        .isEqualTo(6);
    assertBalance(run, "A", "USD", "20", "0");
    assertBalance(run, LedgerService.FIXTURE_EQUITY_ACCOUNT, "USD", "-46", "0");
    assertBalance(run, LedgerService.FIXTURE_EQUITY_ACCOUNT, "EUR", "-16", "0");
  }

  @Test
  void resetDrainsAdmittedWriterAndRejectsNewWritersBeforePublishingTarget() throws Exception {
    var service = LifecycleLoad.service(app, FIXTURE, 2);
    String source = service.resetToBaseline().simulationRunId();
    try (var pool = Executors.newSingleThreadExecutor()) {
      var permit = coordinator.acquireWorkPermit();
      var reset = pool.submit(service::resetToBaseline);
      try (permit) {
        await().atMost(3, TimeUnit.SECONDS).until(() -> coordinator.status().draining());
        assertThatThrownBy(coordinator::acquireWorkPermit)
            .isInstanceOf(SimulationBusyException.class);
        ledger.placeHold(
            permit.simulationRunId(), AccountRef.of("bank-a", "C"), Money.of("2", "USD"));
        assertThat(reset.isDone()).isFalse();
      }
      var target = reset.get(10, TimeUnit.SECONDS).simulationRunId();
      assertKeys(target, "opening-");
      assertBalance(source, "C", "USD", "7", "2");
      assertBalance(target, "C", "USD", "7", "0");
    }
  }
}
