package io.github.mhnuk2007.finsim.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.sim.ReplayVerificationResult;
import io.github.mhnuk2007.finsim.sim.ScenarioRunResult;
import io.github.mhnuk2007.finsim.sim.ScenarioRunner.ReplayReport;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScenarioCommandRunToMapTest {

  @Test
  @SuppressWarnings("unchecked")
  void replayDivergenceReportsFailedStatusEvenWithoutAssertionFailures() throws Exception {
    ScenarioRunResult initial =
        new ScenarioRunResult("replay-divergence", 1L, true, null, null, null, null, List.of());
    ScenarioRunResult replayRun =
        new ScenarioRunResult("replay-divergence", 1L, true, null, null, null, null, List.of());
    ReplayReport report =
        new ReplayReport(
            initial,
            replayRun,
            new ReplayVerificationResult(false, List.of("balance drift"), List.of(), List.of()));

    Method runToMap =
        Class.forName("io.github.mhnuk2007.finsim.cli.ScenarioCommand$Run")
            .getDeclaredMethod("runToMap", ScenarioRunResult.class, ReplayReport.class, int.class);
    runToMap.setAccessible(true);
    Map<String, Object> json = (Map<String, Object>) runToMap.invoke(null, initial, report, 0);

    assertThat(json.get("passed")).isEqualTo(false);
    assertThat(json.get("status")).isEqualTo("FAILED");
  }
}
