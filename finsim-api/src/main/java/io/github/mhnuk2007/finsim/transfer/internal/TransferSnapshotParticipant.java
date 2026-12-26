package io.github.mhnuk2007.finsim.transfer.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SimulationResetContext;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.SnapshotReconciliationRequiredException;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import io.github.mhnuk2007.finsim.simulation.SimulationSnapshotExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Guards simulation snapshots against capturing unsettled transfers (payments, pending reversals,
 * or ATM withdrawals with pending adjustments) whose clearing movements would otherwise have no
 * recoverable transfer row in a restored run (issue #345).
 */
@Component
public class TransferSnapshotParticipant implements SimulationSnapshotExtension {

  static final String PARTICIPANT_ID = "transfers";
  private static final int STATE_VERSION = 1;
  private static final String UNRESOLVED_FIELD = "unresolvedTransfers";

  private enum Transition implements Prepared {
    RESET,
    RESTORE
  }

  private final TransferRepository transferRepository;
  private final ObjectProvider<SimulationRunContext> context;
  private final ObjectMapper mapper = JsonMapper.builder().findAndAddModules().build();

  public TransferSnapshotParticipant(
      TransferRepository transferRepository, ObjectProvider<SimulationRunContext> context) {
    this.transferRepository = transferRepository;
    this.context = context;
  }

  @Override
  public String id() {
    return PARTICIPANT_ID;
  }

  @Override
  public int stateVersion() {
    return STATE_VERSION;
  }

  @Override
  public JsonNode capture() {
    String runId = SimulationRunContext.resolveRunId(context.getIfAvailable());
    long unresolved = transferRepository.countUnresolvedByRunId(runId);
    if (unresolved > 0) {
      throw new SnapshotReconciliationRequiredException(
          "Resolve %d unsettled transfer(s) in run '%s' before creating a snapshot"
              .formatted(unresolved, runId));
    }
    return mapper.createObjectNode().put(UNRESOLVED_FIELD, 0);
  }

  @Override
  public Prepared prepareRestore(JsonNode state) {
    if (state == null || state.isNull() || !state.isObject()) {
      throw new SnapshotIntegrityException("Transfer snapshot state must be a JSON object");
    }
    JsonNode unresolved = state.get(UNRESOLVED_FIELD);
    if (unresolved == null || !unresolved.canConvertToLong() || unresolved.asLong() != 0L) {
      throw new SnapshotIntegrityException(
          "Transfer snapshot contains unresolved clearing movements");
    }
    return Transition.RESTORE;
  }

  @Override
  public Prepared prepareReset(SimulationResetContext context) {
    return Transition.RESET;
  }

  @Override
  public void commit(Prepared prepared) {}

  @Override
  public void abort(Prepared prepared) {}

  @Override
  public boolean ownsClockEvent(String eventName) {
    return false;
  }

  @Override
  public void restoreRows(String runId, JsonNode state) {}

  @Override
  public void activateRestored(String runId, JsonNode state) {}
}
