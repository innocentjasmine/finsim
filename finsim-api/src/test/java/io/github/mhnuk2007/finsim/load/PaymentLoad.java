package io.github.mhnuk2007.finsim.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mhnuk2007.finsim.FinSimApplication;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizeRequest;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.CaptureRequest;
import io.github.mhnuk2007.finsim.authorization.AuthorizationService;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.faults.FaultRuleDto;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** Opt-in service benchmark. Launch only via scripts/payment-load.sh. */
public final class PaymentLoad {
  static final long SEED = 324;
  static final int DELAY_MS = 20;
  private static final int WARMUP = 32;
  private static final MoneyDto CENT = new MoneyDto("0.01", "USD");
  private static final CaptureRequest FULL = new CaptureRequest("0.01", true);

  enum Work {
    HEALTHY,
    DELAY,
    DUPLICATE,
    RECOVERY,
    CAPTURE,
    CAPTURE_DELAY;

    boolean mixed() {
      return this == DELAY || this == CAPTURE_DELAY;
    }

    boolean capture() {
      return this == CAPTURE || this == CAPTURE_DELAY;
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Fixture {
    @Bean
    @Primary
    LocalBanks banks() {
      return new LocalBanks();
    }

    @Bean
    LoadDatabase dataSource() {
      return new LoadDatabase();
    }
  }

  static String url(String bank) {
    return "http://127.0.0.1:" + (bank.equals("bank-a") ? 9001 : 9002);
  }

  public static void main(String[] args) throws Exception {
    int samples = Integer.parseInt(System.getenv("LOAD_SAMPLES"));
    int repeats = Integer.parseInt(System.getenv("LOAD_REPEATS"));
    Path out = Path.of(System.getenv("LOAD_DIR"));
    try (var app =
            SpringApplication.from(FinSimApplication::main)
                .with(Fixture.class)
                .run(
                    "--server.address=127.0.0.1",
                    "--server.port=0",
                    "--logging.level.root=WARN",
                    "--FINSIM_BANK_A_URL=" + url("bank-a"),
                    "--FINSIM_BANK_B_URL=" + url("bank-b"))
                .getApplicationContext();
        var writer = Files.newBufferedWriter(out.resolve("samples.jsonl"))) {
      var load = new PaymentLoad(app);
      var json = new ObjectMapper();
      json.writeValue(
          out.resolve("environment.json").toFile(),
          Map.of(
              "revision",
              System.getenv("LOAD_REVISION"),
              "java",
              System.getProperty("java.runtime.version"),
              "platform",
              System.getProperty("os.name")
                  + " "
                  + System.getProperty("os.arch")
                  + " "
                  + System.getProperty("os.version"),
              "postgres",
              load.jdbc.queryForObject("select version()", String.class),
              "pool",
              LoadDatabase.POOL,
              "heapBytes",
              Runtime.getRuntime().maxMemory(),
              "processors",
              Runtime.getRuntime().availableProcessors(),
              "seed",
              SEED,
              "delayMs",
              DELAY_MS,
              "plan",
              Map.of("warmup", WARMUP, "samples", samples, "repeats", repeats)));
      for (int concurrency : List.of(1, 8, 32)) {
        for (Work work : Work.values()) {
          for (int iteration = 0; iteration <= repeats; iteration++) {
            int n = iteration == 0 ? WARMUP : samples;
            var row = load.run(work, concurrency, iteration, n);
            if (iteration > 0) {
              writer.write(json.writeValueAsString(row));
              writer.newLine();
              writer.flush();
              System.out.printf(
                  "%s c=%d run=%d n=%d %.1f payments/s%n",
                  work, concurrency, iteration, n, n * 1e9 / row.elapsedNs());
            }
          }
        }
      }
    }
  }

  private final JdbcTemplate jdbc;
  private final LoadDatabase db;
  private final LocalBanks banks;
  private final TransferService transfers;
  private final AuthorizationService cards;
  private final FaultService faults;
  private final SimulationLifecycleService simulation;
  private final LoadChecks checks;
  private final AtomicInteger unresolved = new AtomicInteger();
  private final AtomicInteger peak = new AtomicInteger();

  private PaymentLoad(ApplicationContext app) {
    jdbc = app.getBean(JdbcTemplate.class);
    db = app.getBean(LoadDatabase.class);
    banks = app.getBean(LocalBanks.class);
    transfers = app.getBean(TransferService.class);
    cards = app.getBean(AuthorizationService.class);
    faults = app.getBean(FaultService.class);
    simulation = app.getBean(SimulationLifecycleService.class);
    checks = new LoadChecks(jdbc, app.getBean(LedgerService.class));
  }

  record Order(String key, CreateTransferRequest request, String authorization, boolean control) {}

  record Sample(
      String id,
      boolean control,
      long elapsedNs,
      long unknownNs,
      List<LoadDatabase.Lease> leases) {}

  record Row(
      Work work,
      int concurrency,
      int iteration,
      long elapsedNs,
      long heapStart,
      long heapEnd,
      int peakUnresolved,
      Map<String, Object> backlog,
      Map<String, Object> sql,
      List<Sample> samples) {}

  private Row run(Work work, int concurrency, int iteration, int n) throws Exception {
    banks.reset();
    peak.set(0);
    String run = simulation.resetToBaseline().simulationRunId();
    checks.start(run);
    if (work.mixed() || work == Work.DUPLICATE || work == Work.RECOVERY) {
      FaultType type =
          switch (work) {
            case DUPLICATE -> FaultType.DUPLICATE_DELIVERY;
            case RECOVERY -> FaultType.TIMEOUT;
            default -> FaultType.DELAY;
          };
      faults.register(
          new FaultRuleDto(
              null,
              "bank-a",
              type,
              work.mixed() ? DELAY_MS : null,
              1.0,
              null,
              SEED,
              "DEBIT_SOURCE",
              work == Work.RECOVERY
                  ? FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING
                  : FaultBehavior.BEFORE_PROCESSING));
    }
    List<Order> orders = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      String key = "payment-" + SEED + "-" + i;
      boolean control = work.mixed() && i % 2 == 1;
      var from =
          control ? new AccountRefDto("bank-b", "ACC-3") : new AccountRefDto("bank-a", "ACC-1");
      var to =
          control ? new AccountRefDto("bank-a", "ACC-4") : new AccountRefDto("bank-b", "ACC-2");
      var request = new CreateTransferRequest(from, to, CENT, key);
      String auth = null;
      if (work.capture() && !control) {
        var result =
            cards.authorize(
                "auth-" + key, new AuthorizeRequest("sandbox", from, to, CENT, "PT1H", null));
        assertThat(result.replay()).isFalse();
        auth = result.authorization().authorizationId();
      }
      orders.add(new Order(key, request, auth, control));
    }

    List<Sample> samples = new ArrayList<>();
    long elapsed;
    long heapStart;
    long heapEnd;
    jdbc.execute("select pg_stat_statements_reset()");
    db.commits.reset();
    try (var pool = Executors.newFixedThreadPool(concurrency)) {
      var ready = new CountDownLatch(concurrency);
      var go = new CountDownLatch(1);
      List<Future<Sample>> results = new ArrayList<>();
      for (var order : orders) {
        results.add(
            pool.submit(
                () -> {
                  ready.countDown();
                  go.await();
                  return execute(work, order);
                }));
      }
      long start;
      try {
        ready.await();
        heapStart = heap();
        start = System.nanoTime();
      } finally {
        go.countDown();
      }
      for (var future : results) samples.add(future.get());
      elapsed = System.nanoTime() - start;
      heapEnd = heap();
    }
    var sql =
        jdbc.queryForMap(
            """
select sum(calls) filter (where query !~* '^(begin|commit|rollback)') as statements,
       sum(total_exec_time) as execution_ms
from pg_stat_statements
where dbid=(select oid from pg_database where datname=current_database())
  and query not like '%pg_stat_statements%'
""");
    assertThat(db.commits.sum()).isPositive();
    sql.put("commits", db.commits.sum());
    var backlog = checks.backlog(run);
    for (int i = 0; i < n; i++) verifyReplay(work, orders.get(i), samples.get(i));
    banks.verify(n);
    checks.finish(run, work, samples);
    return new Row(
        work,
        concurrency,
        iteration,
        elapsed,
        heapStart,
        heapEnd,
        peak.get(),
        backlog,
        sql,
        samples);
  }

  private Sample execute(Work work, Order order) {
    db.begin();
    long start = System.nanoTime();
    long unknownNs = 0;
    String id;
    if (order.authorization() != null) {
      var result = cards.capture(order.authorization(), order.key(), FULL);
      id = result.captureTransferId();
      assertThat(result.captureTransferState()).isEqualTo("COMPLETED");
    } else {
      var result = transfers.executeTransfer("sandbox", order.key(), order.request());
      assertThat(result.isReplay()).isFalse();
      var tx = result.transfer();
      id = tx.getId();
      if (work == Work.RECOVERY) {
        assertThat(tx.getState()).isEqualTo(TransferState.UNKNOWN);
        long since = System.nanoTime();
        peak.accumulateAndGet(unresolved.incrementAndGet(), Math::max);
        tx = transfers.resolveTransfer(id);
        unresolved.decrementAndGet();
        unknownNs = System.nanoTime() - since;
        assertThat(tx.getId()).isEqualTo(id);
      }
      assertThat(tx.getState()).isEqualTo(TransferState.COMPLETED);
    }
    return new Sample(id, order.control(), System.nanoTime() - start, unknownNs, db.finish());
  }

  private void verifyReplay(Work work, Order order, Sample sample) {
    if (order.authorization() != null) {
      var replay = cards.capture(order.authorization(), order.key(), FULL);
      assertThat(replay.captureTransferId()).isEqualTo(sample.id());
      assertThat(replay.captureTransferIds()).containsExactly(sample.id());
      assertThat(replay.authorizationId()).isEqualTo(order.authorization());
      assertThat(replay.captureTransferState()).isEqualTo("COMPLETED");
      assertThat(new java.math.BigDecimal(replay.capturedAmount())).isEqualByComparingTo("0.01");
      assertThat(replay.state().name()).isEqualTo("CAPTURED");
    } else {
      var replay = transfers.executeTransfer("sandbox", order.key(), order.request());
      assertThat(replay.isReplay()).isTrue();
      assertThat(replay.transfer().getId()).isEqualTo(sample.id());
      assertThat(replay.transfer().getState()).isEqualTo(TransferState.COMPLETED);
    }
    var from = order.request().from();
    var to = order.request().to();
    banks.verifyLeg(
        sample.id(),
        "DEBIT",
        from.institutionId(),
        from.accountReference(),
        work == Work.DUPLICATE ? 2 : 1);
    banks.verifyLeg(sample.id(), "CREDIT", to.institutionId(), to.accountReference(), 1);
  }

  private static long heap() {
    return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
  }
}
