package io.github.mhnuk2007.finsim.sim;

import io.github.mhnuk2007.finsim.sim.CapturedSimulationSnapshot.ParticipantStateEntry;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationBusyException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIncompatibleException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SnapshotParticipant.Prepared;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Framework-independent simulation lifecycle coordinator implementing ADR 0005 D1–D6:
 *
 * <ul>
 *   <li>Shared vs. exclusive lifecycle gate with bounded quiescence and immediate {@code
 *       SIMULATION_BUSY} rejection of new work during draining.
 *   <li>Fixed lock ordering: lifecycle gate before participant/virtual-clock locks.
 *   <li>Two-phase prepare -> DB transaction -> infallible commit protocol distinguishing pre-commit
 *       abort from post-commit {@code FAILED_RESTORE}.
 * </ul>
 */
public final class SimulationCoordinator {

  public static final String DEFAULT_RUN_ID = "default-run";
  public static final Duration DEFAULT_QUIESCE_TIMEOUT = Duration.ofSeconds(5);

  /** Handle representing an active shared lifecycle permit held by mutating simulation work. */
  public interface WorkPermit extends AutoCloseable {
    String simulationRunId();

    @Override
    void close();
  }

  /** Callback executing the transactional database step between prepare and commit phases. */
  @FunctionalInterface
  public interface PersistenceStep {
    void execute(String targetRunId);

    /** A lost commit acknowledgement must not be handled as a proven rollback. */
    default boolean mayHaveCommitted() {
      return false;
    }

    /** Publish the outcome of a committed step before releasing the exclusive drain. */
    default void finish(String targetRunId, SimulationLifecycleState outcome) {}
  }

  /** Diagnostic result of a completed reset or restore transition. */
  public record TransitionResult(
      String simulationRunId, SimulationLifecycleState lifecycleState, long durationMs) {}

  /** Immutable snapshot of the coordinator's current status. */
  public record Status(
      String activeRunId,
      SimulationLifecycleState lifecycleState,
      String bootId,
      int inFlightOperations,
      boolean draining) {}

  private record PreparedEntry(SnapshotParticipant<?> participant, Prepared prepared) {}

  private final String bootId;
  private final Duration quiesceTimeout;
  private final Map<String, SnapshotParticipant<?>> participants;
  private final Clock wallClock;

  private final ReentrantLock gateLock = new ReentrantLock();
  private final Condition allDrained = gateLock.newCondition();

  private String activeRunId;
  private SimulationLifecycleState lifecycleState = SimulationLifecycleState.ACTIVE;
  private int inFlightWork;
  private boolean draining;

  public SimulationCoordinator(List<? extends SnapshotParticipant<?>> participants) {
    this(
        UUID.randomUUID().toString(),
        DEFAULT_QUIESCE_TIMEOUT,
        participants,
        DEFAULT_RUN_ID,
        Clock.systemUTC());
  }

  public SimulationCoordinator(
      String bootId,
      Duration quiesceTimeout,
      List<? extends SnapshotParticipant<?>> participants,
      String initialRunId,
      Clock wallClock) {
    Objects.requireNonNull(bootId, "bootId must not be null");
    if (bootId.isBlank()) {
      throw new IllegalArgumentException("bootId must not be blank");
    }
    Objects.requireNonNull(quiesceTimeout, "quiesceTimeout must not be null");
    if (quiesceTimeout.isNegative()) {
      throw new IllegalArgumentException("quiesceTimeout must not be negative");
    }
    Objects.requireNonNull(participants, "participants must not be null");
    Objects.requireNonNull(initialRunId, "initialRunId must not be null");
    if (initialRunId.isBlank()) {
      throw new IllegalArgumentException("initialRunId must not be blank");
    }
    this.wallClock = Objects.requireNonNull(wallClock, "wallClock must not be null");
    this.bootId = bootId;
    this.quiesceTimeout = quiesceTimeout;
    this.activeRunId = initialRunId;

    Map<String, SnapshotParticipant<?>> indexed = new LinkedHashMap<>();
    for (SnapshotParticipant<?> participant : participants) {
      Objects.requireNonNull(participant, "participant must not be null");
      String id = participant.id();
      if (id == null || id.isBlank()) {
        throw new IllegalArgumentException("participant id must not be blank");
      }
      if (indexed.put(id, participant) != null) {
        throw new IllegalArgumentException("Duplicate snapshot participant id: " + id);
      }
    }
    this.participants = Map.copyOf(indexed);
  }

  public Status status() {
    gateLock.lock();
    try {
      return new Status(activeRunId, lifecycleState, bootId, inFlightWork, draining);
    } finally {
      gateLock.unlock();
    }
  }

  public String bootId() {
    return bootId;
  }

  public Duration quiesceTimeout() {
    return quiesceTimeout;
  }

  /**
   * Acquires a shared lifecycle permit for normal mutating simulation work (such as transfers or
   * advancing the virtual clock), enforcing fixed lock ordering {@code lifecycle gate ->
   * participant / virtual clock locks}.
   */
  public WorkPermit acquireWorkPermit() {
    gateLock.lock();
    try {
      if (lifecycleState == SimulationLifecycleState.FAILED_RESTORE) {
        throw new SimulationRestoreFailedException(
            "Simulation is in FAILED_RESTORE state; run reset to recover.");
      }
      if (draining || lifecycleState == SimulationLifecycleState.RESTORE_PENDING) {
        throw new SimulationBusyException(
            "Simulation lifecycle transition in progress; retry once active.");
      }
      inFlightWork++;
      String runId = activeRunId;
      AtomicBoolean closed = new AtomicBoolean(false);
      return new WorkPermit() {
        @Override
        public String simulationRunId() {
          return runId;
        }

        @Override
        public void close() {
          if (closed.compareAndSet(false, true)) {
            releaseWorkPermit();
          }
        }
      };
    } finally {
      gateLock.unlock();
    }
  }

  public <T> T executeUnderSharedLock(Supplier<T> action) {
    Objects.requireNonNull(action, "action must not be null");
    try (WorkPermit ignored = acquireWorkPermit()) {
      return action.get();
    }
  }

  public void runUnderSharedLock(Runnable action) {
    Objects.requireNonNull(action, "action must not be null");
    try (WorkPermit ignored = acquireWorkPermit()) {
      action.run();
    }
  }

  /**
   * Captures a consistent snapshot across all registered participants under exclusive quiescence,
   * generating a {@code snap-<uuid>} snapshot identifier.
   */
  public CapturedSimulationSnapshot captureSnapshot(
      String name, String description, Instant virtualTimestamp) {
    return captureSnapshot("snap-" + UUID.randomUUID(), name, description, virtualTimestamp);
  }

  /**
   * Captures a consistent snapshot across all registered participants under exclusive quiescence.
   */
  public CapturedSimulationSnapshot captureSnapshot(
      String snapshotId, String name, String description, Instant virtualTimestamp) {
    return captureSnapshot(snapshotId, name, description, virtualTimestamp, Function.identity());
  }

  /**
   * Captures a consistent snapshot across all registered participants under exclusive quiescence
   * and executes {@code onCaptured} before releasing the exclusive gate so downstream persistence
   * cannot skew against concurrent simulation mutations.
   */
  public <T> T captureSnapshot(
      String name,
      String description,
      Instant virtualTimestamp,
      Function<CapturedSimulationSnapshot, T> onCaptured) {
    return captureSnapshot(
        "snap-" + UUID.randomUUID(), name, description, virtualTimestamp, onCaptured);
  }

  /**
   * Captures a consistent snapshot across all registered participants under exclusive quiescence
   * and executes {@code onCaptured} before releasing the exclusive gate.
   */
  public <T> T captureSnapshot(
      String snapshotId,
      String name,
      String description,
      Instant virtualTimestamp,
      Function<CapturedSimulationSnapshot, T> onCaptured) {
    Objects.requireNonNull(snapshotId, "snapshotId must not be null");
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(virtualTimestamp, "virtualTimestamp must not be null");
    Objects.requireNonNull(onCaptured, "onCaptured must not be null");
    if (snapshotId.isBlank() || name.isBlank()) {
      throw new IllegalArgumentException("snapshotId and name must not be blank");
    }

    SimulationLifecycleState previousState = enterExclusiveDrain(false);
    try {
      Map<String, ParticipantStateEntry> captured = new LinkedHashMap<>();
      for (SnapshotParticipant<?> participant : participants.values()) {
        captured.put(
            participant.id(),
            new ParticipantStateEntry(participant.stateVersion(), participant.capture()));
      }
      CapturedSimulationSnapshot snapshot =
          new CapturedSimulationSnapshot(
              snapshotId,
              name.trim(),
              description,
              activeRunId,
              bootId,
              virtualTimestamp,
              Instant.now(wallClock),
              captured);
      return onCaptured.apply(snapshot);
    } finally {
      exitExclusiveDrain(previousState, activeRunId);
    }
  }

  /**
   * Executes ADR 0005 D4's two-phase restore into {@code targetRunId}. Pre-DB-commit failures abort
   * prepared state without mutating live participants; post-DB-commit failures transition the
   * coordinator into {@link SimulationLifecycleState#FAILED_RESTORE}.
   */
  public TransitionResult restore(
      CapturedSimulationSnapshot snapshot, String targetRunId, PersistenceStep dbStep) {
    return restore(snapshot, targetRunId, dbStep, runId -> {});
  }

  public TransitionResult restore(
      CapturedSimulationSnapshot snapshot,
      String targetRunId,
      PersistenceStep dbStep,
      PersistenceStep afterParticipantCommit) {
    Objects.requireNonNull(snapshot, "snapshot must not be null");
    Objects.requireNonNull(targetRunId, "targetRunId must not be null");
    Objects.requireNonNull(dbStep, "dbStep must not be null");
    if (targetRunId.isBlank()) {
      throw new IllegalArgumentException("targetRunId must not be blank");
    }

    long startedNs = System.nanoTime();
    SimulationLifecycleState previousState = enterExclusiveDrain(false);
    List<PreparedEntry> prepared = new ArrayList<>();
    boolean dbCommitted = false;
    SimulationLifecycleState finalState = previousState;
    String finalRunId = activeRunId;

    try {
      validateSnapshotCompatibility(snapshot);

      for (SnapshotParticipant<?> participant : participants.values()) {
        ParticipantStateEntry entry = snapshot.participants().get(participant.id());
        Prepared handle = prepareParticipantRestore(participant, entry.state());
        prepared.add(new PreparedEntry(participant, handle));
      }

      setLifecycleState(SimulationLifecycleState.RESTORE_PENDING);
      dbStep.execute(targetRunId);
      dbCommitted = true;

      for (PreparedEntry entry : prepared) {
        entry.participant().commit(entry.prepared());
      }

      afterParticipantCommit.execute(targetRunId);
      dbStep.finish(targetRunId, SimulationLifecycleState.ACTIVE);
      finalState = SimulationLifecycleState.ACTIVE;
      finalRunId = targetRunId;
      long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
      return new TransitionResult(finalRunId, finalState, durationMs);
    } catch (RuntimeException | Error ex) {
      if (!dbCommitted) {
        abortPreparedQuietly(prepared);
        if (!dbStep.mayHaveCommitted()) {
          throw ex;
        }
      }
      finalState = SimulationLifecycleState.FAILED_RESTORE;
      throw activationFailure(dbStep, targetRunId, ex);
    } finally {
      exitExclusiveDrain(finalState, finalRunId);
    }
  }

  /**
   * Executes ADR 0005 baseline reset into {@code context.targetRunId()}. Reset is permitted even
   * when currently in {@link SimulationLifecycleState#FAILED_RESTORE} so operators can recover
   * cleanly.
   */
  public TransitionResult reset(SimulationResetContext context, PersistenceStep dbStep) {
    Objects.requireNonNull(context, "context must not be null");
    Objects.requireNonNull(dbStep, "dbStep must not be null");

    long startedNs = System.nanoTime();
    SimulationLifecycleState previousState = enterExclusiveDrain(true);
    List<PreparedEntry> prepared = new ArrayList<>();
    boolean dbCommitted = false;
    SimulationLifecycleState finalState = previousState;
    String finalRunId = activeRunId;

    try {
      for (SnapshotParticipant<?> participant : participants.values()) {
        Prepared handle = participant.prepareReset(context);
        prepared.add(new PreparedEntry(participant, handle));
      }

      setLifecycleState(SimulationLifecycleState.RESTORE_PENDING);
      dbStep.execute(context.targetRunId());
      dbCommitted = true;

      for (PreparedEntry entry : prepared) {
        entry.participant().commit(entry.prepared());
      }

      dbStep.finish(context.targetRunId(), SimulationLifecycleState.ACTIVE);
      finalState = SimulationLifecycleState.ACTIVE;
      finalRunId = context.targetRunId();
      long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs);
      return new TransitionResult(finalRunId, finalState, durationMs);
    } catch (RuntimeException | Error ex) {
      if (!dbCommitted) {
        abortPreparedQuietly(prepared);
        if (!dbStep.mayHaveCommitted()) {
          throw ex;
        }
      }
      finalState = SimulationLifecycleState.FAILED_RESTORE;
      throw activationFailure(dbStep, context.targetRunId(), ex);
    } finally {
      exitExclusiveDrain(finalState, finalRunId);
    }
  }

  private static SimulationRestoreFailedException activationFailure(
      PersistenceStep dbStep, String targetRunId, Throwable cause) {
    SimulationRestoreFailedException failure =
        cause instanceof SimulationRestoreFailedException existing
            ? existing
            : new SimulationRestoreFailedException(
                "Post-commit activation failed; simulation entered FAILED_RESTORE.", cause);
    try {
      dbStep.finish(targetRunId, SimulationLifecycleState.FAILED_RESTORE);
    } catch (RuntimeException markerFailure) {
      failure.addSuppressed(markerFailure);
    }
    return failure;
  }

  /** Aligns coordinator run pointer/state during startup initialization (no drain required). */
  public void initializeState(String runId, SimulationLifecycleState initialState) {
    Objects.requireNonNull(runId, "runId must not be null");
    Objects.requireNonNull(initialState, "initialState must not be null");
    if (runId.isBlank()) {
      throw new IllegalArgumentException("runId must not be blank");
    }
    gateLock.lock();
    try {
      if (draining || inFlightWork > 0) {
        throw new SimulationBusyException(
            "Cannot initialize simulation state while work or lifecycle drain is active.");
      }
      this.activeRunId = runId;
      this.lifecycleState = initialState;
    } finally {
      gateLock.unlock();
    }
  }

  private void validateSnapshotCompatibility(CapturedSimulationSnapshot snapshot) {
    if (!bootId.equals(snapshot.bootId())) {
      throw new SnapshotIncompatibleException(
          "Snapshot '%s' was captured under bootId '%s', incompatible with current bootId '%s'."
              .formatted(snapshot.snapshotId(), snapshot.bootId(), bootId));
    }
    for (SnapshotParticipant<?> participant : participants.values()) {
      ParticipantStateEntry entry = snapshot.participants().get(participant.id());
      if (entry == null) {
        throw new SnapshotIntegrityException(
            "Snapshot '%s' is missing required participant '%s'."
                .formatted(snapshot.snapshotId(), participant.id()));
      }
      if (entry.stateVersion() != participant.stateVersion()) {
        throw new SnapshotIncompatibleException(
            "Snapshot '%s' participant '%s' version %d does not match expected version %d."
                .formatted(
                    snapshot.snapshotId(),
                    participant.id(),
                    entry.stateVersion(),
                    participant.stateVersion()));
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static <S> Prepared prepareParticipantRestore(
      SnapshotParticipant<S> participant, Object state) {
    return participant.prepareRestore((S) state);
  }

  private static void abortPreparedQuietly(List<PreparedEntry> prepared) {
    for (int i = prepared.size() - 1; i >= 0; i--) {
      PreparedEntry entry = prepared.get(i);
      try {
        entry.participant().abort(entry.prepared());
      } catch (RuntimeException ignored) {
        // Best-effort abort so remaining prepared participants still clean up.
      }
    }
  }

  private SimulationLifecycleState enterExclusiveDrain(boolean allowDuringFailedRestore) {
    gateLock.lock();
    try {
      if (!allowDuringFailedRestore && lifecycleState == SimulationLifecycleState.FAILED_RESTORE) {
        throw new SimulationRestoreFailedException(
            "Simulation is in FAILED_RESTORE state; run reset to recover.");
      }
      if (draining || lifecycleState == SimulationLifecycleState.RESTORE_PENDING) {
        throw new SimulationBusyException(
            "Another snapshot, reset, or restore operation is already in progress.");
      }

      SimulationLifecycleState priorState = lifecycleState;
      draining = true;
      long remainingNs = quiesceTimeout.toNanos();
      while (inFlightWork > 0) {
        if (remainingNs <= 0L) {
          draining = false;
          allDrained.signalAll();
          throw new SimulationBusyException(
              "Timed out waiting %dms for %d in-flight operation(s) to drain."
                  .formatted(quiesceTimeout.toMillis(), inFlightWork));
        }
        try {
          remainingNs = allDrained.awaitNanos(remainingNs);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          draining = false;
          allDrained.signalAll();
          throw new SimulationBusyException(
              "Interrupted while waiting for in-flight operations to drain.");
        }
      }
      return priorState;
    } finally {
      gateLock.unlock();
    }
  }

  private void setLifecycleState(SimulationLifecycleState nextState) {
    gateLock.lock();
    try {
      this.lifecycleState = nextState;
    } finally {
      gateLock.unlock();
    }
  }

  private void exitExclusiveDrain(SimulationLifecycleState nextState, String nextRunId) {
    gateLock.lock();
    try {
      this.lifecycleState = nextState;
      this.activeRunId = nextRunId;
      this.draining = false;
      allDrained.signalAll();
    } finally {
      gateLock.unlock();
    }
  }

  private void releaseWorkPermit() {
    gateLock.lock();
    try {
      if (inFlightWork > 0) {
        inFlightWork--;
      }
      if (inFlightWork == 0) {
        allDrained.signalAll();
      }
    } finally {
      gateLock.unlock();
    }
  }
}
