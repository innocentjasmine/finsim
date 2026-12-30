package io.github.mhnuk2007.finsim.sim;

import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import java.util.Map;
import java.util.Objects;

/**
 * {@link SnapshotParticipant} for {@link FaultEvaluator}'s per-fault-ID deterministic PRNG state
 * (versioned exact cursors) (ADR 0005 D2/D5).
 */
public final class FaultEvaluatorSnapshotParticipant
    implements SnapshotParticipant<FaultEvaluator.SnapshotState> {

  public static final String PARTICIPANT_ID = "fault-evaluator";
  public static final int STATE_VERSION = DeterministicRandom.STATE_VERSION;

  private record PreparedFaultPrngs(Map<String, DeterministicRandom> instances)
      implements Prepared {}

  private final FaultEvaluator faultEvaluator;

  public FaultEvaluatorSnapshotParticipant(FaultEvaluator faultEvaluator) {
    this.faultEvaluator = Objects.requireNonNull(faultEvaluator, "faultEvaluator must not be null");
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
  public FaultEvaluator.SnapshotState capture() {
    return faultEvaluator.snapshotState();
  }

  @Override
  public Prepared prepareRestore(FaultEvaluator.SnapshotState state) {
    if (state == null || state.prngStates() == null) {
      throw new SnapshotIntegrityException("Fault evaluator snapshot state is incomplete.");
    }
    return new PreparedFaultPrngs(FaultEvaluator.buildPrngInstances(state));
  }

  @Override
  public Prepared prepareReset(SimulationResetContext context) {
    Objects.requireNonNull(context, "context must not be null");
    return new PreparedFaultPrngs(Map.of());
  }

  @Override
  public void commit(Prepared prepared) {
    if (!(prepared instanceof PreparedFaultPrngs state)) {
      throw new IllegalArgumentException("Unexpected prepared state type: " + prepared);
    }
    faultEvaluator.installPrngInstances(state.instances());
  }

  @Override
  public void abort(Prepared prepared) {
    if (!(prepared instanceof PreparedFaultPrngs)) {
      throw new IllegalArgumentException("Unexpected prepared state type: " + prepared);
    }
    // Prepare allocates local DeterministicRandom instances only; nothing to roll back.
  }
}
