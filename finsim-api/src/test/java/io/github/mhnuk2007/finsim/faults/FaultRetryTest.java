package io.github.mhnuk2007.finsim.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.mhnuk2007.finsim.faults.internal.FaultRuleEntity;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleRepository;
import io.github.mhnuk2007.finsim.sim.DeterministicRandom;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FaultRetryTest {
  private record Attempt(String id, List<Integer> counts, FaultEvaluator.SnapshotState position) {}

  private final List<FaultRuleEntity> rows = new ArrayList<>();
  private final List<Attempt> attempts = new ArrayList<>();
  private final AtomicBoolean compete = new AtomicBoolean();

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void drawsAreConsumedPerAttemptEvenAfterRestore(boolean race) {
    var repository = mock(FaultRuleRepository.class);
    var service = new FaultService(repository);
    when(repository.saveAll(any()))
        .thenAnswer(
            call -> {
              rows.clear();
              rows.addAll(call.<List<FaultRuleEntity>>getArgument(0));
              return rows;
            });
    when(repository.findInRegistrationOrder()).thenReturn(rows);
    when(repository.findByTargetInstitutionIgnoreCase("bank-a")).thenReturn(rows);
    when(repository.decrementRemainingCountIfPositive(anyString(), any()))
        .thenAnswer(
            call -> {
              String id = call.getArgument(0);
              attempts.add(new Attempt(id, counts(), service.evaluator().snapshotState()));
              // Interleave a second outbound call exactly between selection and the conditional
              // write.
              // CREDIT can consume wildcard B without drawing from DEBIT-only A.
              if (id.equals("B") && compete.getAndSet(false)) {
                assertThat(service.evaluateOutboundCall("bank-a", "CREDIT").matchedRule().faultId())
                    .isEqualTo("B");
              }
              var row = rows.stream().filter(r -> r.getId().equals(id)).findFirst().orElseThrow();
              if (row.getRemainingCount() == 0) return 0;
              row.setRemainingCount(row.getRemainingCount() - 1);
              return 1;
            });

    service.replaceRules(
        List.of(
            new FaultRuleDto("A", "bank-a", FaultType.TIMEOUT, null, 0.70, 2, 42L, "DEBIT", null),
            new FaultRuleDto("B", "bank-a", FaultType.TIMEOUT, null, 1.0, 1, 43L),
            new FaultRuleDto("C", "bank-a", FaultType.TIMEOUT, null, 1.0, 1, 44L)));
    var rules = service.snapshotActiveRules();
    var start = service.evaluator().snapshotState();
    var first = new Attempt("B", List.of(2, 1, 1), position(1, 15386904305625L));
    var retry = new Attempt("A", List.of(2, 0, 1), position(2, 13493716152507L));

    for (int run = 0; run < 2; run++) {
      if (run == 1) {
        service.replaceRules(rules);
        service.evaluator().restoreState(start);
      }
      attempts.clear();
      compete.set(race);
      var decision = service.evaluateOutboundCall("bank-a", "debit_source");
      assertThat(decision.matchedRule().faultId()).isEqualTo(race ? "A" : "B");
      assertThat(attempts).isEqualTo(race ? List.of(first, first, retry) : List.of(first));
      assertThat(counts()).containsExactly(race ? 1 : 2, 0, 1);
      assertThat(service.evaluator().snapshotState()).isEqualTo((race ? retry : first).position());
    }
  }

  private List<Integer> counts() {
    return rows.stream().map(FaultRuleEntity::getRemainingCount).toList();
  }

  private static FaultEvaluator.SnapshotState position(long draws, long cursor) {
    // Guaranteed B and C never create streams.
    return new FaultEvaluator.SnapshotState(
        Map.of(
            "A",
            new DeterministicRandom.State(42L, draws, DeterministicRandom.STATE_VERSION, cursor)));
  }
}
