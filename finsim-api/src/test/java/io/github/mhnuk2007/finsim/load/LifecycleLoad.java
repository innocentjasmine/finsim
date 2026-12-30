package io.github.mhnuk2007.finsim.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.FinSimApplication;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.simulation.SimulationControlGuard;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties.BaselineBalanceProperty;
import io.github.mhnuk2007.finsim.simulation.SimulationSnapshotExtension;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationAdvisoryLock;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationSnapshotRepository;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationStateRepository;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Opt-in #323 comparison in the disposable load database. Never run against a shared cluster. */
public final class LifecycleLoad {
  private static final int WARMUP = 2;
  private final ApplicationContext app;
  private final JdbcTemplate sql;
  private final LoadDatabase db;
  private final BufferedWriter out;

  private LifecycleLoad(ApplicationContext app, BufferedWriter out) {
    this.app = app;
    this.out = out;
    sql = app.getBean(JdbcTemplate.class);
    db = app.getBean(LoadDatabase.class);
    sql.execute("create extension pg_stat_statements");
  }

  public static void main(String[] args) throws Exception {
    Path dir = Path.of(System.getenv("LOAD_DIR"));
    try (var app =
            SpringApplication.from(FinSimApplication::main)
                .with(PaymentLoad.Fixture.class)
                .run(
                    "--server.address=127.0.0.1",
                    "--server.port=0",
                    "--logging.level.root=WARN",
                    "--FINSIM_BANK_A_URL=" + PaymentLoad.url("bank-a"),
                    "--FINSIM_BANK_B_URL=" + PaymentLoad.url("bank-b"))
                .getApplicationContext();
        var out = Files.newBufferedWriter(dir.resolve("samples.csv"))) {
      var load = new LifecycleLoad(app, out);
      Files.writeString(
          dir.resolve("environment.txt"),
          String.format(
              "revision=%s java=%s os=%s cpus=%d heap=%d warmup=%d samples=%s%n%s%n",
              System.getenv("LOAD_REVISION"),
              System.getProperty("java.runtime.version"),
              System.getProperty("os.name"),
              Runtime.getRuntime().availableProcessors(),
              Runtime.getRuntime().maxMemory(),
              WARMUP,
              System.getenv("LOAD_SAMPLES"),
              load.sql.queryForMap(
                  """
          select version(), current_setting('shared_buffers') buffers,
                 current_setting('synchronous_commit') synchronous_commit,
                 current_setting('fsync') fsync, current_setting('track_functions') track_functions
          """)));
      out.write(
          "accounts,batch,iteration,operation,elapsed_ns,sql_calls,commits,commit_ns,v9_calls,v9_ms\n");
      for (int size : List.of(2, 100, 500, 1000))
        load.run(size, Integer.parseInt(System.getenv("LOAD_SAMPLES")));
    }
  }

  static SimulationLifecycleService service(
      ApplicationContext app, List<BaselineBalanceProperty> accounts, int batch) {
    var props = new SimulationProperties(true, Instant.EPOCH, Duration.ofSeconds(5), accounts);
    return new SimulationLifecycleService(
        app.getBean(SimulationCoordinator.class),
        props,
        new SimulationControlGuard(props),
        app.getBean(VirtualClock.class),
        new OpeningBatches(app, batch),
        app.getBean(FaultService.class),
        app.getBean(SimulationStateRepository.class),
        app.getBean(SimulationSnapshotRepository.class),
        app.getBean(SimulationAdvisoryLock.class),
        app.getBean(Clock.class),
        app.getBean(PlatformTransactionManager.class),
        app.getBeanProvider(SimulationSnapshotExtension.class).orderedStream().toList());
  }

  private record Variant(int batch, SimulationLifecycleService service, String snapshot) {}

  private void run(int size, int samples) throws IOException {
    var accounts = new ArrayList<BaselineBalanceProperty>();
    for (int i = 0; i < size; i++)
      accounts.add(
          new BaselineBalanceProperty(
              i % 2 == 0 ? "bank-a" : "bank-b",
              String.format(Locale.ROOT, "BENCH-%04d", i),
              "100.00000000",
              "USD"));
    var variants = new ArrayList<Variant>();
    for (int batch : List.of(0, 50, 100, 250)) {
      var service = service(app, accounts, batch);
      service.resetToBaseline();
      variants.add(
          new Variant(
              batch,
              service,
              service.captureSnapshot("baseline-" + size + "-" + batch, null).snapshotId()));
    }
    // Rotate the leading variant to spread JIT, checkpoint and table-growth effects.
    for (int i = 0; i < WARMUP + samples; i++) {
      for (int j = 0; j < variants.size(); j++) {
        var v = variants.get((i + j) % variants.size());
        int iteration = i - WARMUP + 1;
        var prefix = size + "," + v.batch() + "," + iteration + ",";
        var reset = measure(prefix, "reset", iteration, v.service()::resetToBaseline);
        measure(
            prefix,
            "capture",
            iteration,
            () -> v.service().captureSnapshot("capture-" + prefix, null));
        var restore =
            measure(prefix, "restore", iteration, () -> v.service().restoreSnapshot(v.snapshot()));
        if (i == WARMUP || i == WARMUP + samples - 1) {
          check(reset.simulationRunId(), size, v.batch());
          check(restore.simulationRunId(), size, v.batch());
        }
      }
      out.flush();
      if (i % 10 == 0) System.out.printf("accounts=%d round=%d%n", size, i + 1);
    }
  }

  private void check(String run, int size, int batch) {
    int entries = batch == 0 ? 1 : Math.ceilDiv(size, batch);
    var ledger = app.getBean(LedgerService.class);
    assertThat(ledger.auditRunBalances(run).balancedAcrossAllAccounts()).isTrue();
    assertThat(ledger.listAccountBalances(run))
        .hasSize(size + 1)
        .allSatisfy(
            a ->
                assertThat(a.settledBalance())
                    .isEqualByComparingTo(
                        a.account().equals(LedgerService.FIXTURE_EQUITY)
                            ? String.valueOf(-100 * size)
                            : "100"));
    assertThat(
            sql.queryForObject(
                "select count(*) from journal_entries where simulation_run_id=?",
                Integer.class,
                run))
        .isEqualTo(entries);
    assertThat(
            sql.queryForObject(
                "select count(*) from journal_postings where simulation_run_id=?",
                Integer.class,
                run))
        .isEqualTo(size + entries);
  }

  private record Trigger(long calls, double ms) {}

  private Trigger trigger() {
    sql.execute("select pg_stat_force_next_flush()");
    return sql.queryForObject(
        """
      select coalesce(sum(calls),0), coalesce(sum(total_time),0) from pg_stat_user_functions
      where funcname='enforce_balanced_journal_entry'
      """,
        (rs, row) -> new Trigger(rs.getLong(1), rs.getDouble(2)));
  }

  private <T> T measure(String prefix, String op, int iteration, Supplier<T> action)
      throws IOException {
    Trigger before = trigger();
    sql.execute("select pg_stat_statements_reset()");
    db.commitNs.reset();
    db.commits.reset();
    db.begin();
    long start = System.nanoTime();
    T result;
    long elapsed;
    try {
      result = action.get();
      elapsed = System.nanoTime() - start;
    } finally {
      db.finish();
    }
    long calls =
        sql.queryForObject(
            """
      select coalesce(sum(calls),0) from pg_stat_statements where toplevel
      and query not like '%pg_stat_statements%' and query !~* '^(begin|commit|rollback)'
      """,
            Long.class);
    Trigger after = trigger();
    if (iteration > 0)
      out.write(
          prefix
              + op
              + ","
              + elapsed
              + ","
              + calls
              + ","
              + db.commits.sum()
              + ","
              + db.commitNs.sum()
              + ","
              + (after.calls() - before.calls())
              + ","
              + (after.ms() - before.ms())
              + "\n");
    return result;
  }
}
