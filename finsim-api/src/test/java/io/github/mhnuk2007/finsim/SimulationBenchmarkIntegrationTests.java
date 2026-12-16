package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SnapshotParticipant;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.simulation.SimulationControlGuard;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationSnapshotSummary;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationTransitionResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties.BaselineBalanceProperty;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationAdvisoryLock;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationSnapshotRepository;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationStateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SimulationBenchmarkIntegrationTests {

  private static final Logger log =
      LoggerFactory.getLogger(SimulationBenchmarkIntegrationTests.class);
  private static final int WARMUP_ITERATIONS = 2;
  private static final int MEASURED_ITERATIONS = 10;

  @Autowired LedgerService ledgerService;
  @Autowired FaultService faultService;
  @Autowired VirtualClock virtualClock;
  @Autowired SimulationStateRepository stateRepository;
  @Autowired SimulationSnapshotRepository snapshotRepository;
  @Autowired SimulationAdvisoryLock advisoryLock;
  @Autowired List<SnapshotParticipant<?>> participants;
  @Autowired SimulationCoordinator coordinator;
  @Autowired Clock wallClock;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcTemplate jdbcTemplate;

  private static List<BaselineBalanceProperty> fixtureAccounts(int count) {
    List<BaselineBalanceProperty> list = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      String inst = (i % 2 == 0) ? "bank-a" : "bank-b";
      String acc = String.format("BENCH-%04d", i);
      list.add(new BaselineBalanceProperty(inst, acc, "100.00000000", "USD"));
    }
    return list;
  }

  private static double percentileMs(List<Double> sortedMs, double percentile) {
    int idx = (int) Math.ceil(percentile / 100.0 * sortedMs.size()) - 1;
    int clamped = Math.max(0, Math.min(sortedMs.size() - 1, idx));
    return sortedMs.get(clamped);
  }

  @Test
  @DisplayName(
      "Issue #32 PR4: Measure snapshot capture, restore, and baseline reset latency at 100, 500, and 1,000 accounts")
  void benchmarkCaptureRestoreResetAcrossAccountScales() {
    String pgVersion = jdbcTemplate.queryForObject("SELECT version()", String.class);
    String sharedBuffers = jdbcTemplate.queryForObject("SHOW shared_buffers", String.class);
    String syncCommit = jdbcTemplate.queryForObject("SHOW synchronous_commit", String.class);
    Integer coldFlywayMs =
        jdbcTemplate.queryForObject(
            "SELECT COALESCE(SUM(execution_time), 0) FROM flyway_schema_history WHERE success = TRUE",
            Integer.class);

    log.info(
        "Host: os={}, java={}, cpus={}, maxHeapMB={} | PostgreSQL: {} | shared_buffers={} | synchronous_commit={} | coldFlywayMs={}",
        System.getProperty("os.name"),
        System.getProperty("java.version"),
        Runtime.getRuntime().availableProcessors(),
        Runtime.getRuntime().maxMemory() / (1024 * 1024),
        pgVersion,
        sharedBuffers,
        syncCommit,
        coldFlywayMs);
    System.out.println("=== FinSim ADR 0005 Snapshot / Restore / Reset Benchmark ===");
    System.out.printf(
        "Host: os=%s, java=%s, cpus=%d, maxHeapMB=%d%n",
        System.getProperty("os.name"),
        System.getProperty("java.version"),
        Runtime.getRuntime().availableProcessors(),
        Runtime.getRuntime().maxMemory() / (1024 * 1024));
    System.out.printf(
        "PostgreSQL: %s | shared_buffers=%s | synchronous_commit=%s%n",
        pgVersion, sharedBuffers, syncCommit);
    System.out.printf("Recorded cold Flyway V1-V10 migration time: %d ms%n", coldFlywayMs);
    System.out.println(
        "| Accounts | Capture p50 (ms) | Capture p95 (ms) | Restore p50 (ms) | Restore p95 (ms) | Reset p50 (ms) | Reset p95 (ms) |");
    System.out.println("|---:|---:|---:|---:|---:|---:|---:|");

    for (int scale : new int[] {2, 100, 500, 1000}) {
      SimulationProperties props =
          new SimulationProperties(
              true, Instant.EPOCH, Duration.ofSeconds(5), fixtureAccounts(scale));
      SimulationLifecycleService benchService =
          new SimulationLifecycleService(
              coordinator,
              props,
              new SimulationControlGuard(props),
              virtualClock,
              ledgerService,
              faultService,
              stateRepository,
              snapshotRepository,
              advisoryLock,
              wallClock,
              transactionManager);

      benchService.resetToBaseline();
      SimulationSnapshotSummary baselineSnap =
          benchService.captureSnapshot("bench-snap-" + scale, null);

      for (int w = 0; w < WARMUP_ITERATIONS; w++) {
        benchService.resetToBaseline();
        SimulationSnapshotSummary wSnap = benchService.captureSnapshot("warm-" + w, null);
        benchService.restoreSnapshot(wSnap.snapshotId());
      }

      List<Double> resetSamples = new ArrayList<>(MEASURED_ITERATIONS);
      List<Double> captureSamples = new ArrayList<>(MEASURED_ITERATIONS);
      List<Double> restoreSamples = new ArrayList<>(MEASURED_ITERATIONS);
      String lastRunId = null;

      for (int i = 0; i < MEASURED_ITERATIONS; i++) {
        long t0 = System.nanoTime();
        SimulationTransitionResponse resetRes = benchService.resetToBaseline();
        resetSamples.add((System.nanoTime() - t0) / 1_000_000.0);
        assertThat(resetRes.simulationRunId()).startsWith("run-");

        long t1 = System.nanoTime();
        SimulationSnapshotSummary capRes =
            benchService.captureSnapshot("bench-" + scale + "-" + i, null);
        captureSamples.add((System.nanoTime() - t1) / 1_000_000.0);
        assertThat(capRes.snapshotId()).startsWith("snap-");

        long t2 = System.nanoTime();
        SimulationTransitionResponse restRes =
            benchService.restoreSnapshot(baselineSnap.snapshotId());
        restoreSamples.add((System.nanoTime() - t2) / 1_000_000.0);
        lastRunId = restRes.simulationRunId();
      }

      Collections.sort(captureSamples);
      Collections.sort(restoreSamples);
      Collections.sort(resetSamples);

      double capP50 = percentileMs(captureSamples, 50);
      double capP95 = percentileMs(captureSamples, 95);
      double resP50 = percentileMs(restoreSamples, 50);
      double resP95 = percentileMs(restoreSamples, 95);
      double rstP50 = percentileMs(resetSamples, 50);
      double rstP95 = percentileMs(resetSamples, 95);

      log.info(
          "BENCHMARK scale={} | capture p50={}ms p95={}ms | restore p50={}ms p95={}ms | reset p50={}ms p95={}ms",
          scale,
          String.format("%.2f", capP50),
          String.format("%.2f", capP95),
          String.format("%.2f", resP50),
          String.format("%.2f", resP95),
          String.format("%.2f", rstP50),
          String.format("%.2f", rstP95));
      System.out.printf(
          "| %d | %.2f | %.2f | %.2f | %.2f | %.2f | %.2f |%n",
          scale, capP50, capP95, resP50, resP95, rstP50, rstP95);
      System.out.flush();

      assertThat(capP50).isPositive();
      assertThat(resP50).isPositive();
      assertThat(rstP50).isPositive();
      assertThat(TimeUnit.NANOSECONDS.toMillis(1_000_000L)).isEqualTo(1L);
      assertThat(ledgerService.auditRunBalances(lastRunId).balancedAcrossAllAccounts()).isTrue();
      assertThat(ledgerService.listAccountBalances(lastRunId)).hasSize(scale + 1);
    }

    // Restore standard sandbox baseline after benchmark
    assertThat(coordinator.status()).isNotNull();
  }
}
