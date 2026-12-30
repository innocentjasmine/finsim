package io.github.mhnuk2007.finsim.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import io.github.mhnuk2007.finsim.core.LedgerInvariants;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SimulationResetContext;
import io.github.mhnuk2007.finsim.sim.SnapshotParticipant.Prepared;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.SnapshotReconciliationRequiredException;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class TransferSnapshotParticipantTest {

  private TransferRepository transferRepository;
  private SimulationRunContext runContext;
  private TransferSnapshotParticipant participant;

  @BeforeEach
  void setUp() {
    transferRepository = mock(TransferRepository.class);
    runContext = mock(SimulationRunContext.class);
    @SuppressWarnings("unchecked")
    ObjectProvider<SimulationRunContext> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(runContext);
    when(runContext.activeRunId()).thenReturn("run-1");
    participant = new TransferSnapshotParticipant(transferRepository, provider);
  }

  @Test
  @DisplayName("capture rejects snapshots when run has unresolved transfers (issue #345)")
  void captureRejectsUnresolvedTransfers() {
    when(transferRepository.countUnresolvedByRunId("run-1")).thenReturn(2L);

    assertThatThrownBy(() -> participant.capture())
        .isInstanceOf(SnapshotReconciliationRequiredException.class)
        .satisfies(
            ex ->
                assertThat(((SnapshotReconciliationRequiredException) ex).code())
                    .isEqualTo(ApiErrorCode.RECONCILIATION_REQUIRED.code()))
        .hasMessageContaining("2 unsettled transfer(s)")
        .hasMessageContaining("run-1");
  }

  @Test
  @DisplayName("capture succeeds when all transfers in run are settled and round-trips cleanly")
  void captureSucceedsWhenAllSettled() {
    when(transferRepository.countUnresolvedByRunId("run-1")).thenReturn(0L);

    JsonNode captured = participant.capture();

    assertThat(captured.get("unresolvedTransfers").asLong()).isZero();
    assertThat(participant.id()).isEqualTo("transfers");
    assertThat(participant.stateVersion()).isEqualTo(1);
    assertThat(participant.ownsClockEvent("auth:expiry:1")).isFalse();

    Prepared prepared = participant.prepareRestore(captured);
    participant.restoreRows("run-2", captured);
    participant.activateRestored("run-2", captured);
    participant.commit(prepared);
    participant.abort(prepared);

    Prepared reset =
        participant.prepareReset(
            new SimulationResetContext("run-3", Instant.parse("2026-12-26T00:00:00Z")));
    participant.commit(reset);
  }

  @Test
  @DisplayName("prepareRestore rejects null or non-zero unresolvedTransfers payload")
  void prepareRestoreRejectsInvalidState() {
    JsonMapper mapper = JsonMapper.builder().build();
    JsonNode nonZero = mapper.createObjectNode().put("unresolvedTransfers", 1);
    JsonNode missingField = mapper.createObjectNode();

    assertThatThrownBy(() -> participant.prepareRestore(null))
        .isInstanceOf(SnapshotIntegrityException.class);
    assertThatThrownBy(() -> participant.prepareRestore(missingField))
        .isInstanceOf(SnapshotIntegrityException.class);
    assertThatThrownBy(() -> participant.prepareRestore(nonZero))
        .isInstanceOf(SnapshotIntegrityException.class)
        .hasMessageContaining("unresolved clearing");
  }

  @Test
  @DisplayName("falls back to default simulation run id when SimulationRunContext is absent")
  void usesDefaultRunIdWithoutContext() {
    @SuppressWarnings("unchecked")
    ObjectProvider<SimulationRunContext> emptyProvider = mock(ObjectProvider.class);
    when(emptyProvider.getIfAvailable()).thenReturn(null);
    TransferSnapshotParticipant standalone =
        new TransferSnapshotParticipant(transferRepository, emptyProvider);

    when(transferRepository.countUnresolvedByRunId(LedgerInvariants.DEFAULT_SIMULATION_RUN_ID))
        .thenReturn(1L);

    assertThatThrownBy(standalone::capture)
        .isInstanceOf(SnapshotReconciliationRequiredException.class)
        .hasMessageContaining(LedgerInvariants.DEFAULT_SIMULATION_RUN_ID);
  }
}
