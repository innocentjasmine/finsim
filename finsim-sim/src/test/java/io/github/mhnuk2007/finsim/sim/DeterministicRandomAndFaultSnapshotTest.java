package io.github.mhnuk2007.finsim.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DeterministicRandomAndFaultSnapshotTest {

  @Test
  void invalidStateOrBoundCannotAdvanceTheStream() {
    DeterministicRandom random = new DeterministicRandom(42L);
    DeterministicRandom.State initial = random.snapshotState();
    assertThat(initial.version()).isEqualTo(2);
    assertThat(DeterministicRandom.fromState(initial).nextInt(10)).isZero();
    assertThatThrownBy(() -> random.nextInt(0)).isInstanceOf(IllegalArgumentException.class);
    assertThat(random.snapshotState()).isEqualTo(initial);
    assertThatThrownBy(() -> new DeterministicRandom.State(42L, -1L))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeterministicRandom.State(42L, 1L, 3, 0L))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeterministicRandom.State(42L, 1L, 2, 1L << 48))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void oneBoundedIntAndOneDoubleHaveDifferentContinuations() {
    DeterministicRandom source = new DeterministicRandom(42L);
    assertThat(source.nextInt(10)).isZero();
    DeterministicRandom.State afterInt = source.snapshotState();
    assertThat(DeterministicRandom.fromState(afterInt).nextDouble()).isEqualTo(0.05466526274716077);
    assertThat(DeterministicRandom.fromState(new DeterministicRandom.State(42L, 1L)).nextDouble())
        .isEqualTo(0.6832234717598454);
  }

  @Test
  void repeatedRestoresMatchJavaRandomAcrossMixedCallsStartingAtZero() {
    int[] bounds = {1, 2, 10, 1_073_741_825, 1024, Integer.MAX_VALUE};
    for (long seed : new long[] {0, 42, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
      Random reference = new Random(seed);
      DeterministicRandom actual = new DeterministicRandom(seed);
      for (int i = 0; i < 10_000; i++) {
        if (i % 997 == 0) {
          assertThat(actual.drawIndex()).isEqualTo(i);
          actual = DeterministicRandom.fromState(actual.snapshotState());
        }
        if (i % 7 == 0) {
          assertThat(actual.nextDouble()).isEqualTo(reference.nextDouble());
        } else {
          int bound = bounds[i % bounds.length];
          assertThat(actual.nextInt(bound)).isEqualTo(reference.nextInt(bound));
        }
      }
    }
  }

  @Test
  void legacyOffsetsMatchDoubleOnlyStreams() {
    for (long count : new long[] {0, 1, 2, 17, 4095, 1_000_000}) {
      Random expected = new Random(-13L);
      for (long i = 0; i < count; i++) {
        expected.nextDouble();
      }
      DeterministicRandom actual =
          DeterministicRandom.fromState(new DeterministicRandom.State(-13L, count));
      assertThat(actual.drawIndex()).isEqualTo(count);
      for (int i = 0; i < 1024; i++) {
        assertThat(actual.nextDouble()).isEqualTo(expected.nextDouble());
      }
    }
  }

  @Test
  void reproducesExactNextDoubleSequenceFromSeedAndDrawIndex() {
    DeterministicRandom original = new DeterministicRandom(1337L);
    for (int i = 0; i < 7; i++) {
      original.nextDouble();
    }

    DeterministicRandom.State captured = original.snapshotState();
    assertThat(captured.seed()).isEqualTo(1337L);
    assertThat(captured.drawIndex()).isEqualTo(7L);

    List<Double> expectedTail = new ArrayList<>();
    for (int i = 0; i < 15; i++) {
      expectedTail.add(original.nextDouble());
    }

    DeterministicRandom restored = DeterministicRandom.fromState(captured);
    List<Double> actualTail = new ArrayList<>();
    for (int i = 0; i < 15; i++) {
      actualTail.add(restored.nextDouble());
    }

    assertThat(actualTail).isEqualTo(expectedTail);
    assertThat(restored.drawIndex()).isEqualTo(22L);
  }

  @Test
  void unseededPrngBecomesReproducibleOnceSnapshotted() {
    DeterministicRandom unseeded = new DeterministicRandom(null);
    unseeded.nextDouble();
    unseeded.nextDouble();

    DeterministicRandom.State captured = unseeded.snapshotState();
    List<Double> expected =
        List.of(unseeded.nextDouble(), unseeded.nextDouble(), unseeded.nextDouble());

    DeterministicRandom restored = DeterministicRandom.fromState(captured);
    List<Double> actual =
        List.of(restored.nextDouble(), restored.nextDouble(), restored.nextDouble());
    assertThat(actual).isEqualTo(expected);
  }

  @Test
  void faultEvaluatorSnapshotRestoresExactPerRuleSequence() {
    FaultEvaluator evaluator = new FaultEvaluator();
    FaultRule rule = new FaultRule("r-prob", "bank-b", FaultType.TIMEOUT, null, 0.45, null, 98765L);

    for (int i = 0; i < 5; i++) {
      evaluator.evaluate(List.of(rule), "bank-b");
    }

    FaultEvaluator.SnapshotState checkpoint = evaluator.snapshotState();
    assertThat(checkpoint.prngStates()).containsKey("r-prob");
    assertThat(checkpoint.prngStates().get("r-prob").drawIndex()).isEqualTo(5L);

    List<Boolean> expectedSequence = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      expectedSequence.add(evaluator.evaluate(List.of(rule), "bank-b").decision().triggered());
    }

    // Mutate further, then restore checkpoint and verify identical outcome stream.
    for (int i = 0; i < 10; i++) {
      evaluator.evaluate(List.of(rule), "bank-b");
    }
    evaluator.restoreState(checkpoint);

    List<Boolean> replayedSequence = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      replayedSequence.add(evaluator.evaluate(List.of(rule), "bank-b").decision().triggered());
    }
    assertThat(replayedSequence).isEqualTo(expectedSequence);
  }

  @Test
  void faultEvaluatorParticipantPreparesWithoutMutatingAndResetsCleanly() {
    FaultEvaluator evaluator = new FaultEvaluator();
    FaultRule rule = new FaultRule("r1", "bank-b", FaultType.DELAY, 100, 0.5, null, 11L);
    evaluator.evaluate(List.of(rule), "bank-b");

    FaultEvaluatorSnapshotParticipant participant =
        new FaultEvaluatorSnapshotParticipant(evaluator);
    FaultEvaluator.SnapshotState snap = participant.capture();
    evaluator.evaluate(List.of(rule), "bank-b");
    assertThat(evaluator.snapshotState().prngStates().get("r1").drawIndex()).isEqualTo(2L);

    SnapshotParticipant.Prepared prepared = participant.prepareRestore(snap);
    // Prepare must not mutate live state until commit.
    assertThat(evaluator.snapshotState().prngStates().get("r1").drawIndex()).isEqualTo(2L);

    participant.abort(prepared);
    assertThat(evaluator.snapshotState().prngStates().get("r1").drawIndex()).isEqualTo(2L);

    SnapshotParticipant.Prepared commitReady = participant.prepareRestore(snap);
    participant.commit(commitReady);
    assertThat(evaluator.snapshotState().prngStates().get("r1").drawIndex()).isEqualTo(1L);

    SnapshotParticipant.Prepared resetReady =
        participant.prepareReset(new SimulationResetContext("run-2", java.time.Instant.EPOCH));
    assertThat(evaluator.snapshotState().prngStates()).isNotEmpty();
    participant.commit(resetReady);
    assertThat(evaluator.snapshotState().prngStates()).isEmpty();

    assertThatThrownBy(() -> participant.prepareRestore(null))
        .isInstanceOf(SimulationLifecycleExceptions.SnapshotIntegrityException.class);
  }
}
