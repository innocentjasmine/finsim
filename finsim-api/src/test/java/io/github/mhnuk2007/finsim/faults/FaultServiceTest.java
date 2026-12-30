package io.github.mhnuk2007.finsim.faults;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.mhnuk2007.finsim.faults.internal.FaultRuleEntity;
import io.github.mhnuk2007.finsim.faults.internal.FaultRuleRepository;
import io.github.mhnuk2007.finsim.sim.FaultBehavior;
import io.github.mhnuk2007.finsim.sim.FaultDecision;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultType;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleState;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshotParticipant;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;

class FaultServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-25T10:00:00Z");

  private FaultRuleRepository repository;
  private FaultService faultService;

  @BeforeEach
  void setUp() {
    repository = mock(FaultRuleRepository.class);
    faultService = new FaultService(repository, Clock.fixed(NOW, ZoneOffset.UTC), null);
  }

  @Test
  void equalPositionsUseRuleIdEvenIfRepositoryReturnsTheReverseOrder() {
    FaultRuleEntity first =
        new FaultRuleEntity("a", "bank-b", FaultType.DELAY, 1, 1.0, 1, null, NOW);
    FaultRuleEntity last =
        new FaultRuleEntity("z", "bank-b", FaultType.TIMEOUT, null, 1.0, 1, null, NOW);
    when(repository.findByTargetInstitutionIgnoreCase("bank-b"))
        .thenReturn(List.of(last, first))
        .thenReturn(List.of(first, last));
    when(repository.decrementRemainingCountIfPositive(any(), any())).thenReturn(1);

    for (int attempt = 0; attempt < 2; attempt++) {
      FaultDecision decision = faultService.evaluateOutboundCall("bank-b", "debit_source");
      assertThat(decision.matchedRule().faultId()).isEqualTo("a");
    }
    verify(repository, times(2)).decrementRemainingCountIfPositive(eq("a"), any());
  }

  @Test
  @DisplayName(
      "Issue #147: evaluateOutboundCall retries when atomic remaining_count decrement contends")
  void evaluateOutboundCallRetriesOnAtomicDecrementContention() {
    FaultRuleEntity rule =
        new FaultRuleEntity("f-1", "bank-b", FaultType.TIMEOUT, null, 1.0, 2, null, NOW);
    when(repository.findByTargetInstitutionIgnoreCase("bank-b")).thenReturn(List.of(rule));
    when(repository.decrementRemainingCountIfPositive(eq("f-1"), any())).thenReturn(0, 1);

    FaultDecision decision = faultService.evaluateOutboundCall("bank-b");

    assertThat(decision.triggered()).isTrue();
    assertThat(decision.faultType()).isEqualTo(FaultType.TIMEOUT);
    verify(repository, times(2)).decrementRemainingCountIfPositive(eq("f-1"), any());
  }

  @Test
  @DisplayName(
      "Issue #147: evaluateOutboundCall retries when OptimisticLockingFailureException is thrown")
  void evaluateOutboundCallRetriesOnOptimisticLockingFailure() {
    FaultRuleEntity rule =
        new FaultRuleEntity("f-2", "bank-b", FaultType.TIMEOUT, null, 1.0, 1, null, NOW);
    when(repository.findByTargetInstitutionIgnoreCase("bank-b")).thenReturn(List.of(rule));
    when(repository.decrementRemainingCountIfPositive(eq("f-2"), any()))
        .thenThrow(new OptimisticLockingFailureException("Concurrent update"))
        .thenReturn(1);

    FaultDecision decision = faultService.evaluateOutboundCall("bank-b");

    assertThat(decision.triggered()).isTrue();
    assertThat(decision.faultType()).isEqualTo(FaultType.TIMEOUT);
    verify(repository, times(2)).decrementRemainingCountIfPositive(eq("f-2"), any());
  }

  @Test
  @DisplayName(
      "Issue #147: evaluateOutboundCall falls back to FaultDecision.none() after exhausting bounded retries")
  void evaluateOutboundCallReturnsNoneWhenRetriesExhausted() {
    FaultRuleEntity rule =
        new FaultRuleEntity("f-3", "bank-b", FaultType.TIMEOUT, null, 1.0, 1, null, NOW);
    when(repository.findByTargetInstitutionIgnoreCase("bank-b")).thenReturn(List.of(rule));
    when(repository.decrementRemainingCountIfPositive(eq("f-3"), any())).thenReturn(0);

    FaultDecision decision = faultService.evaluateOutboundCall("bank-b");

    assertThat(decision.triggered()).isFalse();
    verify(repository, times(16)).decrementRemainingCountIfPositive(eq("f-3"), any());
  }

  @Test
  @DisplayName("Registration resets PRNG state for the saved rule id")
  void registerResetsPrngForSavedId() {
    FaultEvaluator evaluator = mock(FaultEvaluator.class);
    FaultRuleEntity saved =
        new FaultRuleEntity("generated-id", "bank-b", FaultType.TIMEOUT, null, 1.0, null, 42L, NOW);
    when(repository.save(any(FaultRuleEntity.class))).thenReturn(saved);
    FaultService service =
        new FaultService(repository, evaluator, Clock.fixed(NOW, ZoneOffset.UTC));

    FaultRuleDto created =
        service.register(
            new FaultRuleDto("client-id", "bank-b", FaultType.TIMEOUT, null, null, null, 42L));

    assertThat(created.faultId()).isEqualTo("generated-id");
    verify(evaluator).resetPrng("generated-id");
  }

  @Test
  @DisplayName("Stage targeting and RESPONSE_LOST_AFTER_PROCESSING map and validate cleanly")
  void stageTargetingAndBehaviorMappingAndValidation() {
    FaultRuleEntity stagedRule =
        new FaultRuleEntity(
            "f-staged",
            "bank-b",
            FaultType.TIMEOUT,
            null,
            1.0,
            1,
            42L,
            "CREDIT",
            FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING,
            NOW);
    when(repository.findByTargetInstitutionIgnoreCase("bank-b")).thenReturn(List.of(stagedRule));
    when(repository.decrementRemainingCountIfPositive(eq("f-staged"), any())).thenReturn(1);

    assertThat(faultService.evaluateOutboundCall("bank-b", "debit_source").triggered()).isFalse();

    FaultDecision creditHit = faultService.evaluateOutboundCall("bank-b", "credit_destination");
    assertThat(creditHit.triggered()).isTrue();
    assertThat(creditHit.behavior()).isEqualTo(FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING);

    assertThatThrownBy(
            () ->
                faultService.register(
                    FaultRuleDto.of(
                        null,
                        "bank-b",
                        FaultType.TIMEOUT,
                        null,
                        1.0,
                        1,
                        null,
                        "BOGUS_STAGE",
                        FaultBehavior.BEFORE_PROCESSING)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported fault stage");

    assertThatThrownBy(
            () ->
                faultService.register(
                    FaultRuleDto.of(
                        null,
                        "bank-b",
                        FaultType.DELAY,
                        50,
                        1.0,
                        1,
                        null,
                        "CREDIT",
                        FaultBehavior.RESPONSE_LOST_AFTER_PROCESSING)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("RESPONSE_LOST_AFTER_PROCESSING");
  }

  @Test
  @DisplayName(
      "Issue #32: register, delete, and clearAll acquire coordinator gate and reject FAILED_RESTORE")
  @SuppressWarnings("unchecked")
  void mutatingOperationsRespectCoordinatorGate() {
    VirtualClock clock = VirtualClock.at(NOW);
    SimulationCoordinator coordinator =
        new SimulationCoordinator(
            "boot-fault-gate",
            Duration.ofSeconds(1),
            List.of(new VirtualClockSnapshotParticipant(clock, "boot-fault-gate")),
            "run-1",
            Clock.fixed(NOW, ZoneOffset.UTC));
    coordinator.initializeState("run-1", SimulationLifecycleState.FAILED_RESTORE);

    ObjectProvider<SimulationCoordinator> provider = Mockito.mock(ObjectProvider.class);
    Mockito.when(provider.getIfAvailable()).thenReturn(coordinator);

    FaultService gatedService =
        new FaultService(repository, Clock.fixed(NOW, ZoneOffset.UTC), null, provider);

    assertThatThrownBy(
            () ->
                gatedService.register(
                    new FaultRuleDto(null, "bank-b", FaultType.TIMEOUT, null, 1.0, 1, null)))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThatThrownBy(() -> gatedService.delete("fault-1"))
        .isInstanceOf(SimulationRestoreFailedException.class);
    assertThatThrownBy(gatedService::clearAll).isInstanceOf(SimulationRestoreFailedException.class);
    Mockito.verifyNoInteractions(repository);
  }
}
