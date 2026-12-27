package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.metrics.IMetricsTracker;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizationResponse;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizeRequest;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.CaptureRequest;
import io.github.mhnuk2007.finsim.authorization.AuthorizationService;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Opt-in #325 contention experiment using #324's independent accounts and payment size. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@EnabledIfEnvironmentVariable(named = "FINSIM_CAPTURE_LOAD", matches = "true")
class CapturePoolIntegrationTests {
  @TestConfiguration(proxyBeanMethods = false)
  static class PoolConfig {
    @Bean
    HikariDataSource dataSource(JdbcConnectionDetails pg) {
      var pool = new HikariDataSource();
      pool.setJdbcUrl(pg.getJdbcUrl());
      pool.setUsername(pg.getUsername());
      pool.setPassword(pg.getPassword());
      pool.setMaximumPoolSize(4);
      pool.setMetricsTrackerFactory(
          (name, stats) ->
              new IMetricsTracker() {
                @Override
                public void recordConnectionUsageMillis(long ms) {
                  if (longest.get() != null) longest.set(Math.max(ms, longest.get()));
                }
              });
      return pool;
    }
  }

  private static final ThreadLocal<Long> longest = new ThreadLocal<>();
  private static final CaptureRequest PARTIAL = new CaptureRequest("0.01", false);
  private static final CreateTransferRequest CONTROL =
      new CreateTransferRequest(
          new AccountRefDto("bank-b", "ACC-3"),
          new AccountRefDto("bank-a", "ACC-4"),
          new MoneyDto("0.01", "USD"),
          "control");
  @Autowired HikariDataSource pool;
  @Autowired SimulationLifecycleService lifecycle;
  @Autowired LedgerService ledger;
  @Autowired AuthorizationService cards;
  @Autowired TransferService transfers;
  @MockitoBean ParticipantClient bank;

  enum Mode {
    PROMPT,
    DELAY,
    LOST_REPLY
  }

  record Timing(AuthorizationResponse result, long nanos, long holdMs) {}

  @Test
  void comparePoolPressure() throws Exception {
    when(bank.queryLegStatus(anyString(), anyString(), anyString()))
        .thenAnswer(
            call ->
                Optional.of(
                    new LegResponsePayload(
                        call.getArgument(1),
                        call.getArgument(2),
                        "COMPLETED",
                        null,
                        "applied",
                        "SYNTHETIC")));
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      for (var mode : Mode.values()) {
        measure(workers, mode, 2);
        measure(workers, mode, 36);
      }
    }
  }

  private void measure(ExecutorService workers, Mode mode, int batches) throws Exception {
    String run = lifecycle.resetToBaseline().simulationRunId();
    ledger.postOpeningBalances(
        run,
        "independent-accounts",
        Instant.EPOCH,
        324L,
        List.of(
            new OpeningBalanceAllocation(AccountRef.of("bank-b", "ACC-3"), Money.of("1000", "USD")),
            new OpeningBalanceAllocation(
                AccountRef.of("bank-a", "ACC-4"), Money.of("250", "USD"))));
    var captures = new ArrayList<Long>();
    var controls = new ArrayList<Long>();
    var holds = new ArrayList<Long>();
    var pinned = new AtomicInteger();
    var probe = new Probe();
    var sampling =
        workers.submit(
            () -> {
              probe.sample();
              return null;
            });
    try {
      for (int batch = 0; batch < batches; batch++) {
        var ids = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
          ids.add(
              cards
                  .authorize(
                      "authorize-" + batch + "-" + i,
                      new AuthorizeRequest(
                          "sandbox",
                          new AccountRefDto("bank-a", "ACC-1"),
                          new AccountRefDto("bank-b", "ACC-2"),
                          new MoneyDto("0.02", "USD"),
                          "PT1H",
                          null))
                  .authorization()
                  .authorizationId());
        }
        var entered = new CountDownLatch(3);
        when(bank.applyLeg(anyString(), anyString(), any()))
            .thenAnswer(
                call -> {
                  LegRequestPayload leg = call.getArgument(2);
                  if (leg != null && leg.accountReference().equals("ACC-1")) {
                    if (TransactionSynchronizationManager.isActualTransactionActive())
                      pinned.incrementAndGet();
                    entered.countDown();
                    if (mode != Mode.PROMPT) Thread.sleep(150);
                  }
                  if (mode == Mode.LOST_REPLY
                      && leg != null
                      && leg.accountReference().equals("ACC-2"))
                    return PaymentCallOutcome.timedOut("lost after credit");
                  return PaymentCallOutcome.completed(call.getArgument(1));
                });
        List<Future<Timing>> pending = new ArrayList<>();
        for (String id : ids) pending.add(workers.submit(() -> capture(id)));
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
        var repeat = workers.submit(() -> cards.capture(ids.getFirst(), "capture-324", PARTIAL));
        List<Future<Long>> other = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
          String key = "control-" + batch + "-" + i;
          other.add(
              workers.submit(
                  () -> {
                    long start = System.nanoTime();
                    var result = transfers.executeTransfer("sandbox", key, CONTROL);
                    assertThat(result.transfer().getState()).isEqualTo(TransferState.COMPLETED);
                    return System.nanoTime() - start;
                  }));
        }
        assertThat(repeat.get()).isEqualTo(pending.getFirst().get().result());
        for (var f : other) controls.add(f.get());
        for (var f : pending) {
          var t = f.get();
          captures.add(t.nanos());
          holds.add(t.holdMs());
          var result = t.result();
          if (mode == Mode.LOST_REPLY) {
            assertThat(result.captureTransferState()).isEqualTo("UNKNOWN");
            assertThat(transfers.resolveTransfer(result.captureTransferId()).getState())
                .isEqualTo(TransferState.COMPLETED);
          } else assertThat(result.captureTransferState()).isEqualTo("COMPLETED");
          assertThat(ledger.listEntriesForTransaction(run, result.captureTransferId())).hasSize(1);
          assertThat(cards.voidAuthorization(result.authorizationId(), "void-324").capturedAmount())
              .isEqualTo("0.01000000");
        }
      }
    } finally {
      probe.stop = true;
      sampling.get();
    }
    assertThat(ledger.auditRunBalances(run).balancedAcrossAllAccounts()).isTrue();
    System.out.printf(
        java.util.Locale.ROOT,
        "capture-pool %s n=%d controls=%d pinned=%d activeMax=%d pendingMax=%d lockWaitersMax=%d"
            + " lockAgeMaxMs=%.2f holdP95Ms=%d captureP95Ms=%.2f controlP95Ms=%.2f%n",
        mode,
        captures.size(),
        controls.size(),
        pinned.get(),
        probe.active,
        probe.pending,
        probe.locks,
        probe.age,
        p95(holds),
        p95(captures) / 1e6,
        p95(controls) / 1e6);
  }

  private Timing capture(String id) {
    longest.set(0L);
    try {
      long start = System.nanoTime();
      var result = cards.capture(id, "capture-324", PARTIAL);
      return new Timing(result, System.nanoTime() - start, longest.get());
    } finally {
      longest.remove();
    }
  }

  private static long p95(List<Long> values) {
    values.sort(null);
    return values.get((values.size() * 95 - 1) / 100);
  }

  // A separate observer must be able to read lock waits even when all four leases are busy.
  private class Probe {
    volatile boolean stop;
    int active, pending, locks;
    double age;

    void sample() throws Exception {
      var metrics = pool.getHikariPoolMXBean();
      try (var connection =
              DriverManager.getConnection(
                  pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
          var statement = connection.createStatement()) {
        while (!stop) {
          active = Math.max(active, metrics.getActiveConnections());
          pending = Math.max(pending, metrics.getThreadsAwaitingConnection());
          try (var rs =
              statement.executeQuery(
                  """
                  select count(*), max(extract(epoch from clock_timestamp()-waitstart)*1000)
                  from pg_locks where not granted
                  """)) {
            rs.next();
            locks = Math.max(locks, rs.getInt(1));
            age = Math.max(age, rs.getDouble(2));
          }
          Thread.sleep(5);
        }
      }
    }
  }
}
