package io.github.mhnuk2007.finsim.simulation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.mhnuk2007.finsim.core.LedgerInvariants;
import io.github.mhnuk2007.finsim.faults.FaultRuleDto;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleEntity;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleRepository;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultEvaluatorSnapshotParticipant;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator.WorkPermit;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleState;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshotParticipant;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.AdvanceClockRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SimulationRunContextTest {

  private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

  @Test
  @DisplayName(
      "Issue #32: SimulationRunContext binds WorkPermit runId on current thread and cleans up on close")
  void runContextTracksWorkPermitAndExplicitRunOverride() {
    VirtualClock clock = VirtualClock.at(T0);
    SimulationCoordinator coordinator =
        new SimulationCoordinator(
            "boot-1",
            Duration.ofSeconds(1),
            List.of(new VirtualClockSnapshotParticipant(clock, "boot-1")),
            "run-alpha",
            Clock.fixed(T0, ZoneOffset.UTC));
    SimulationRunContext ctx = new SimulationRunContext(coordinator);

    assertThat(ctx.activeRunId()).isEqualTo("run-alpha");
    try (WorkPermit permit = ctx.acquireWorkPermit()) {
      assertThat(permit.simulationRunId()).isEqualTo("run-alpha");
      assertThat(ctx.activeRunId()).isEqualTo("run-alpha");

      String inner = ctx.executeWithRunId("run-historical", ctx::activeRunId);
      assertThat(inner).isEqualTo("run-historical");
      assertThat(ctx.activeRunId()).isEqualTo("run-alpha");
    }
    assertThat(ctx.activeRunId()).isEqualTo("run-alpha");

    try (WorkPermit defaultPermit = SimulationRunContext.acquirePermitOrDefault(null)) {
      assertThat(defaultPermit.simulationRunId())
          .isEqualTo(LedgerInvariants.DEFAULT_SIMULATION_RUN_ID);
    }
  }

  @Test
  @DisplayName(
      "Issue #32: VirtualClockService acquires shared work permit and rejects FAILED_RESTORE")
  void virtualClockServiceHonorsCoordinatorGate() {
    VirtualClock clock = VirtualClock.at(T0);
    SimulationCoordinator coordinator =
        new SimulationCoordinator(
            "boot-1",
            Duration.ofSeconds(1),
            List.of(new VirtualClockSnapshotParticipant(clock, "boot-1")),
            "run-1",
            Clock.fixed(T0, ZoneOffset.UTC));
    coordinator.initializeState("run-1", SimulationLifecycleState.FAILED_RESTORE);

    SimulationProperties props = new SimulationProperties(true, T0);
    VirtualClockService clockService =
        new VirtualClockService(
            clock, new SimulationControlGuard(props), new SimulationRunContext(coordinator));

    assertThatThrownBy(() -> clockService.advance(new AdvanceClockRequest("PT1H", null)))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThat(clockService.currentState().virtualNow()).isEqualTo(T0);
  }

  @Test
  @DisplayName("Issue #32: FaultService.snapshotActiveRules and replaceRules preserve rule IDs")
  @SuppressWarnings("unchecked")
  void faultServiceSnapshotAndReplacePreservesRuleIds() {
    FaultRuleRepository repo = mock(FaultRuleRepository.class);
    FaultRuleEntity active =
        new FaultRuleEntity(
            "fault-keep-id",
            "bank-b",
            FaultType.DELAY,
            120,
            0.5,
            3,
            99L,
            "CREDIT",
            FaultBehavior.BEFORE_PROCESSING,
            T0);
    FaultRuleEntity exhausted =
        new FaultRuleEntity("fault-done", "bank-b", FaultType.TIMEOUT, null, 1.0, 0, null, T0);
    when(repo.findInRegistrationOrder()).thenReturn(List.of(active, exhausted));

    FaultService faultService = new FaultService(repo, Clock.fixed(T0, ZoneOffset.UTC), null);
    List<FaultRuleDto> snap = faultService.snapshotActiveRules();
    assertThat(snap).hasSize(1);
    assertThat(snap.getFirst().faultId()).isEqualTo("fault-keep-id");

    faultService.replaceRules(snap);
    ArgumentCaptor<List<FaultRuleEntity>> savedCaptor = ArgumentCaptor.forClass(List.class);
    org.mockito.Mockito.verify(repo).deleteAllInBatch();
    org.mockito.Mockito.verify(repo).saveAll(savedCaptor.capture());
    assertThat(savedCaptor.getValue()).hasSize(1);
    assertThat(savedCaptor.getValue().getFirst().getId()).isEqualTo("fault-keep-id");
    assertThat(savedCaptor.getValue().getFirst().getRemainingCount()).isEqualTo(3);

    FaultEvaluatorSnapshotParticipant participant =
        new FaultEvaluatorSnapshotParticipant(faultService.evaluator());
    assertThat(participant.capture().prngStates()).isEmpty();
  }
}
