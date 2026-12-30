package io.github.mhnuk2007.finsim.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.management.ThreadMXBean;
import io.github.mhnuk2007.finsim.FinSimApplication;
import io.github.mhnuk2007.finsim.faults.FaultRuleDto;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleEntity;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleRepository;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.function.ToLongFunction;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opt-in #327 profile. Uses the disposable #324 database and never installs a production bean. */
public final class FaultLoad {
  private static final int WORKERS = 4;
  private static final int WARMUP = 32;
  private static final ThreadMXBean ALLOC = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
  private static final Comparator<FaultRuleEntity> ORDER =
      Comparator.comparingLong(FaultRuleEntity::getRegistrationOrder)
          .thenComparing(FaultRuleEntity::getId);
  private static final String ACTIVE =
      "select f from FaultRuleEntity f where upper(f.targetInstitution) = upper(:target) "
          + "and (f.remainingCount is null or f.remainingCount > 0) order by f.registrationOrder, f.id";

  enum Pathway {
    DEFENSIVE,
    QUERY_ONLY,
    ACTIVE_SQL
  }

  enum History {
    EMPTY,
    ACTIVE,
    MIXED,
    DEPLETED,
    NO_MATCH
  }

  private record Fixture(int size, History history) {
    int active() {
      return switch (history) {
        case EMPTY, DEPLETED -> 0;
        case MIXED -> size / 10;
        default -> size;
      };
    }
  }

  private final JdbcTemplate jdbc;
  private final FaultService service;
  private final FaultRuleRepository repository;
  private final EntityManager em;
  private final TransactionTemplate tx;
  private final FaultEvaluator evaluator = new FaultEvaluator();

  private FaultLoad(ApplicationContext app) {
    jdbc = app.getBean(JdbcTemplate.class);
    service = app.getBean(FaultService.class);
    repository = app.getBean(FaultRuleRepository.class);
    em =
        SharedEntityManagerCreator.createSharedEntityManager(
            app.getBean(EntityManagerFactory.class));
    tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
  }

  public static void main(String[] args) throws Exception {
    int samples = Integer.parseInt(System.getenv("LOAD_SAMPLES"));
    int repeats = Integer.parseInt(System.getenv("LOAD_REPEATS"));
    Path out = Path.of(System.getenv("LOAD_DIR"));
    assertThat(ALLOC.isThreadAllocatedMemoryEnabled()).isTrue();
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
        var workers = Executors.newFixedThreadPool(WORKERS)) {
      new FaultLoad(app).profile(out, workers, samples, repeats);
    }
  }

  private void profile(Path out, ExecutorService workers, int samples, int repeats)
      throws Exception {
    verifyReplay();
    verifyBudget(workers);
    var json = new ObjectMapper();
    var results = new ArrayList<Result>();
    var fixtures = new ArrayList<>(List.of(new Fixture(0, History.EMPTY)));
    for (int size : List.of(10, 1000)) {
      for (History history : History.values()) {
        if (history != History.EMPTY) fixtures.add(new Fixture(size, history));
      }
    }
    try (var plans = Files.newBufferedWriter(out.resolve("plans.txt"));
        var raw = Files.newBufferedWriter(out.resolve("samples.jsonl"))) {
      for (var fixture : fixtures) {
        seed(fixture);
        for (boolean filter : List.of(false, true)) {
          plans.write(fixture + " activeFilter=" + filter + "\n");
          String sql =
              "explain (analyze, buffers) select * from fault_rules where upper(target_institution)=upper(?) "
                  + (filter ? "and (remaining_count is null or remaining_count > 0) " : "")
                  + "order by registration_order,id";
          for (String line : jdbc.queryForList(sql, String.class, "BANK-0"))
            plans.write(line + "\n");
        }
        for (boolean shared : List.of(true, false)) {
          var paths = new ArrayList<>(List.of(Pathway.values()));
          for (int run = 0; run <= repeats; run++) {
            Outcomes reference = null;
            Collections.rotate(paths, 1);
            for (var path : paths) {
              var calls = measure(workers, fixture, shared, path, run == 0 ? WARMUP : samples);
              // Shared callers can reach the monitor in any order. Compare the winner
              // multiset and every stream position, not the scheduling of individual workers.
              var outcomes =
                  new Outcomes(
                      calls.stream().map(Call::winner).filter(Objects::nonNull).sorted().toList(),
                      evaluator.snapshotState());
              if (reference == null) reference = outcomes;
              else
                assertThat(outcomes)
                    .as("%s %s shared=%s", fixture, path, shared)
                    .isEqualTo(reference);
              if (run == 0) continue;
              var result = summarize(fixture, shared, path, run, calls);
              results.add(result);
              raw.write(json.writeValueAsString(Map.of("result", result, "calls", calls)));
              raw.newLine();
              System.out.println(result);
            }
          }
        }
      }
    }
    json.writerWithDefaultPrettyPrinter()
        .writeValue(
            out.resolve("summary.json").toFile(),
            Map.of(
                "revision",
                System.getenv("LOAD_REVISION"),
                "java",
                System.getProperty("java.runtime.version"),
                "postgres",
                jdbc.queryForObject("show server_version", String.class),
                "workers",
                WORKERS,
                "warmup",
                WARMUP,
                "samples",
                samples,
                "repeats",
                repeats,
                "results",
                results));
  }

  private void seed(Fixture fixture) {
    jdbc.execute("truncate fault_rules");
    // IDs run backwards so ID order alone cannot stand in for registration order.
    jdbc.update(
        """
        insert into fault_rules(id,target_institution,fault_type,remaining_count,stage,probability,seed,registration_order)
        select b || '-' || (? - i), 'bank-' || b, 'TIMEOUT',
          case when i <= ? then 0 else null end,
          case when ? then 'CREDIT' when i % 2 = 0 then 'DEBIT' else null end,
          0.25, 42 + i, i
        from generate_series(0,?) b cross join generate_series(1,?) i
        """,
        fixture.size,
        fixture.size - fixture.active(),
        fixture.history == History.NO_MATCH,
        WORKERS - 1,
        fixture.size);
    jdbc.execute("analyze fault_rules");
  }

  private record Outcomes(List<String> winners, FaultEvaluator.SnapshotState streams) {}

  private record Call(
      int rows, String winner, long waitNs, long evaluateNs, long totalNs, long bytes) {}

  private record Result(
      int size,
      History history,
      boolean shared,
      Pathway path,
      int run,
      int rows,
      long bytesPerCall,
      long waitP95Ns,
      long evaluateP95Ns,
      long totalP95Ns) {}

  private static Result summarize(
      Fixture f, boolean shared, Pathway path, int run, List<Call> calls) {
    return new Result(
        f.size,
        f.history,
        shared,
        path,
        run,
        calls.getFirst().rows,
        calls.stream().mapToLong(Call::bytes).sum() / calls.size(),
        p95(calls, Call::waitNs),
        p95(calls, Call::evaluateNs),
        p95(calls, Call::totalNs));
  }

  private static long p95(List<Call> calls, ToLongFunction<Call> metric) {
    return calls.stream().mapToLong(metric).sorted().toArray()[(95 * calls.size() - 1) / 100];
  }

  private List<Call> measure(ExecutorService pool, Fixture f, boolean shared, Pathway path, int n)
      throws Exception {
    evaluator.resetAll();
    var calls =
        parallel(
            pool,
            worker -> {
              var batch = new ArrayList<Call>();
              String bank = "BANK-" + (shared ? 0 : worker);
              for (int i = worker; i < n; i += WORKERS) batch.add(call(path, bank));
              return batch;
            });
    int expected = path == Pathway.ACTIVE_SQL ? f.active() : f.size;
    assertThat(calls).hasSize(n).allMatch(c -> c.rows == expected);
    if (f.active() == 0 || f.history == History.NO_MATCH) {
      assertThat(calls).allMatch(c -> c.winner == null);
      assertThat(evaluator.snapshotState().prngStates()).isEmpty();
    } else {
      assertThat(calls).anyMatch(c -> c.winner != null);
      assertThat(evaluator.snapshotState().prngStates()).isNotEmpty();
    }
    return calls;
  }

  private Call call(Pathway path, String bank) {
    long bytes = ALLOC.getCurrentThreadAllocatedBytes();
    long start = System.nanoTime();
    var sample =
        tx.execute(
            status -> {
              var rows =
                  path == Pathway.ACTIVE_SQL
                      ? em.createQuery(ACTIVE, FaultRuleEntity.class)
                          .setParameter("target", bank)
                          .getResultList()
                      : repository.findByTargetInstitutionIgnoreCase(bank);
              var candidates = rows.stream().filter(FaultRuleEntity::isActive);
              if (path == Pathway.DEFENSIVE) candidates = candidates.sorted(ORDER);
              var rules = candidates.map(FaultRuleEntity::toDomain).toList();
              if (rules.isEmpty()) return new Call(rows.size(), null, 0, 0, 0, 0);

              // Time entry separately. evaluate() re-enters this same intrinsic monitor.
              long before = System.nanoTime();
              FaultEvaluator.EvaluationResult result;
              long entered;
              long end;
              synchronized (evaluator) {
                entered = System.nanoTime();
                result = evaluator.evaluate(rules, bank, "debit_source");
                end = System.nanoTime();
              }
              var winner = result.decision().matchedRule();
              if (winner != null && winner.remainingCount() != null) {
                // Only the serial replay probe has finite winners.
                assertThat(
                        repository.decrementRemainingCountIfPositive(
                            winner.faultId(), Instant.now()))
                    .isEqualTo(1);
              }
              return new Call(
                  rows.size(),
                  winner == null ? null : winner.faultId(),
                  entered - before,
                  end - entered,
                  0,
                  0);
            });
    return new Call(
        sample.rows,
        sample.winner,
        sample.waitNs,
        sample.evaluateNs,
        System.nanoTime() - start,
        ALLOC.getCurrentThreadAllocatedBytes() - bytes);
  }

  private static <T> List<T> parallel(ExecutorService pool, IntFunction<List<T>> work)
      throws Exception {
    var start = new CyclicBarrier(WORKERS);
    var tasks = new ArrayList<Future<List<T>>>();
    for (int worker = 0; worker < WORKERS; worker++) {
      int id = worker;
      tasks.add(
          pool.submit(
              () -> {
                start.await(30, TimeUnit.SECONDS);
                return work.apply(id);
              }));
    }
    var results = new ArrayList<T>();
    for (var task : tasks) results.addAll(task.get(5, TimeUnit.MINUTES));
    return results;
  }

  private void verifyBudget(ExecutorService pool) throws Exception {
    int budget = 7;
    service.replaceRules(
        List.of(new FaultRuleDto("limited", "bank-0", FaultType.TIMEOUT, null, 1.0, budget, 42L)));
    var hits =
        parallel(
            pool,
            worker -> {
              var winners = new ArrayList<String>();
              for (int i = 0; i < 16; i++) {
                var decision =
                    service.evaluateOutboundCall(worker == 3 ? "bank-1" : "BANK-0", "DEBIT");
                if (worker == 3) assertThat(decision.triggered()).isFalse();
                if (decision.triggered()) winners.add(decision.matchedRule().faultId());
                assertThat(repository.findById("limited").orElseThrow().getRemainingCount())
                    .isNotNegative();
              }
              return winners;
            });
    assertThat(hits).hasSize(budget).containsOnly("limited");
    assertThat(repository.findById("limited").orElseThrow().getRemainingCount()).isZero();
  }

  private record Step(String winner, List<Integer> counts, FaultEvaluator.SnapshotState state) {}

  private Step step(String winner, FaultEvaluator engine) {
    return new Step(
        winner,
        repository.findInRegistrationOrder().stream()
            .map(FaultRuleEntity::getRemainingCount)
            .toList(),
        engine.snapshotState());
  }

  private void verifyReplay() {
    service.replaceRules(
        List.of(
            new FaultRuleDto("z", "Bank-0", FaultType.TIMEOUT, null, 0.7, 2, 42L, "DEBIT", null),
            new FaultRuleDto("b", "bank-0", FaultType.TIMEOUT, null, 1.0, 2, 43L),
            new FaultRuleDto("a", "bank-0", FaultType.TIMEOUT, null, 1.0, null, 44L)));
    service.evaluator().resetAll();
    // Snapshot after one miss, with a live cursor and one remaining wildcard hit.
    assertThat(service.evaluateOutboundCall("BANK-0", "debit_source").matchedRule().faultId())
        .isEqualTo("b");
    var rules = service.snapshotActiveRules();
    var state = service.evaluator().snapshotState();
    var reference = new ArrayList<Step>();
    for (int i = 0; i < 6; i++) {
      var winner = service.evaluateOutboundCall("BANK-0", "debit_source").matchedRule();
      reference.add(step(winner.faultId(), service.evaluator()));
    }
    assertThat(reference).extracting(Step::winner).containsExactly("z", "z", "b", "a", "a", "a");
    for (var path : Pathway.values()) {
      service.replaceRules(rules);
      evaluator.restoreState(state);
      for (var expected : reference) {
        assertThat(step(call(path, "BANK-0").winner, evaluator))
            .as("%s after restore", path)
            .isEqualTo(expected);
      }
    }

    // Restore assigns distinct positions. Force ties separately with reverse-ID insertion.
    service.replaceRules(rules);
    jdbc.update("update fault_rules set registration_order = 0");
    assertThat(repository.findByTargetInstitutionIgnoreCase("BANK-0"))
        .extracting(FaultRuleEntity::getId)
        .containsExactly("a", "b", "z");
    for (var path : Pathway.values()) {
      evaluator.restoreState(state);
      assertThat(call(path, "BANK-0").winner).isEqualTo("a");
      assertThat(evaluator.snapshotState()).isEqualTo(state);
    }
  }
}
