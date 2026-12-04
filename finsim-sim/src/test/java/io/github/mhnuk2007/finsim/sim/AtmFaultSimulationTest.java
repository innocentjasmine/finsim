package io.github.mhnuk2007.finsim.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.sim.AtmFaultSimulator.Scenario;
import io.github.mhnuk2007.finsim.sim.AtmFaultSimulator.SimulatedDispenseOutcome;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AtmFaultSimulationTest {

  @Test
  void coversAllNineAtmFaultScenariosDeterministically() {
    AtmCassetteInventory inv1 = AtmCassetteInventory.defaultUsd();
    BigDecimal startCash = inv1.totalCash();
    AtmFaultSimulator sim1 = new AtmFaultSimulator(inv1, 42L);

    // 1. Full successful cash dispense
    SimulatedDispenseOutcome full =
        sim1.executeDispense("tx-full", new BigDecimal("200.00"), Scenario.FULL_DISPENSE, null, 0L);
    assertThat(full.status()).isEqualTo("DISPENSED");
    assertThat(full.dispensedAmount()).isEqualByComparingTo("200.00");
    assertThat(full.unfulfilledAmount()).isEqualByComparingTo("0.00");
    assertThat(inv1.totalCash()).isEqualByComparingTo(startCash.subtract(new BigDecimal("200.00")));

    // 2. Partial dispense caused by mechanical jam (seed-reproducible)
    AtmFaultSimulator sim2a = new AtmFaultSimulator(AtmCassetteInventory.defaultUsd(), 99L);
    AtmFaultSimulator sim2b = new AtmFaultSimulator(AtmCassetteInventory.defaultUsd(), 99L);
    SimulatedDispenseOutcome jamA =
        sim2a.executeDispense("tx-jam", new BigDecimal("200.00"), Scenario.PARTIAL_JAM, null, 0L);
    SimulatedDispenseOutcome jamB =
        sim2b.executeDispense("tx-jam", new BigDecimal("200.00"), Scenario.PARTIAL_JAM, null, 0L);
    assertThat(jamA.status()).isEqualTo("PARTIALLY_DISPENSED");
    assertThat(jamA.reasonCode()).isEqualTo("ATM_HARDWARE_FAULT");
    assertThat(jamA.dispensedAmount()).isPositive().isLessThan(new BigDecimal("200.00"));
    assertThat(jamA.dispensedAmount()).isEqualByComparingTo(jamB.dispensedAmount());
    assertThat(sim2a.inventory().totalCash())
        .isEqualByComparingTo(startCash.subtract(jamA.dispensedAmount()));

    // 3. Complete failure before dispensing
    SimulatedDispenseOutcome preFail =
        sim2a.executeDispense(
            "tx-prefail", new BigDecimal("100.00"), Scenario.PRE_DISPENSE_FAILURE, null, 0L);
    assertThat(preFail.status()).isEqualTo("NOT_DISPENSED");
    assertThat(preFail.dispensedAmount()).isZero();
    assertThat(preFail.reasonCode()).isEqualTo("ATM_HARDWARE_FAULT");

    // 4. Power failure after partial dispensing -> DIAGNOSTICS_PENDING then PARTIALLY_DISPENSED
    AtmFaultSimulator simPower = new AtmFaultSimulator(AtmCassetteInventory.defaultUsd(), 7L);
    SimulatedDispenseOutcome powerInit =
        simPower.executeDispense(
            "tx-power",
            new BigDecimal("200.00"),
            Scenario.POWER_LOSS_AFTER_PARTIAL,
            new BigDecimal("80.00"),
            0L);
    assertThat(powerInit.status()).isEqualTo("DIAGNOSTICS_PENDING");
    assertThat(simPower.queryStatus("tx-power").orElseThrow().status())
        .isEqualTo("DIAGNOSTICS_PENDING");
    SimulatedDispenseOutcome powerSettled = simPower.queryStatus("tx-power").orElseThrow();
    assertThat(powerSettled.status()).isEqualTo("PARTIALLY_DISPENSED");
    assertThat(powerSettled.dispensedAmount()).isEqualByComparingTo("80.00");
    assertThat(powerSettled.unfulfilledAmount()).isEqualByComparingTo("120.00");

    // 5 & 6. Network timeout / lost acknowledgement after successful physical dispensing
    AtmFaultSimulator simTimeout = new AtmFaultSimulator(AtmCassetteInventory.defaultUsd(), 7L);
    SimulatedDispenseOutcome timedOutFull =
        simTimeout.executeDispense(
            "tx-to", new BigDecimal("100.00"), Scenario.TIMEOUT_AFTER_FULL_DISPENSE, null, 0L);
    assertThat(timedOutFull.transportTimeoutSimulated()).isTrue();
    assertThat(timedOutFull.status()).isEqualTo("DISPENSED");
    assertThat(simTimeout.queryStatus("tx-to").orElseThrow().status()).isEqualTo("DISPENSED");

    SimulatedDispenseOutcome lostAck =
        simTimeout.executeDispense(
            "tx-lost", new BigDecimal("50.00"), Scenario.LOST_ACK_AFTER_DISPENSE, null, 0L);
    assertThat(lostAck.transportTimeoutSimulated()).isTrue();
    assertThat(lostAck.dispensedAmount()).isEqualByComparingTo("50.00");

    // 7. Duplicate dispense confirmation never decrements inventory twice
    BigDecimal beforeDup = simTimeout.inventory().totalCash();
    SimulatedDispenseOutcome dup1 =
        simTimeout.executeDispense(
            "tx-dup", new BigDecimal("50.00"), Scenario.DUPLICATE_DISPENSE_CONFIRMATION, null, 0L);
    SimulatedDispenseOutcome dup2 =
        simTimeout.executeDispense(
            "tx-dup", new BigDecimal("50.00"), Scenario.DUPLICATE_DISPENSE_CONFIRMATION, null, 0L);
    assertThat(dup1).isEqualTo(dup2);
    assertThat(dup1.duplicateDelivery()).isTrue();
    assertThat(simTimeout.inventory().totalCash())
        .isEqualByComparingTo(beforeDup.subtract(new BigDecimal("50.00")));

    // 8. Delayed physical status notification
    SimulatedDispenseOutcome delayed =
        simTimeout.executeDispense(
            "tx-delay", new BigDecimal("20.00"), Scenario.DELAYED_STATUS_NOTIFICATION, null, 150L);
    assertThat(delayed.simulatedDelayMs()).isEqualTo(150L);

    // 9. Cassette depletion
    AtmCassetteInventory low = new AtmCassetteInventory("USD", Map.of(new BigDecimal("20"), 2));
    AtmFaultSimulator simLow = new AtmFaultSimulator(low, 1L);
    SimulatedDispenseOutcome depleted =
        simLow.executeDispense(
            "tx-empty", new BigDecimal("100.00"), Scenario.FULL_DISPENSE, null, 0L);
    assertThat(depleted.status()).isEqualTo("NOT_DISPENSED");
    assertThat(depleted.reasonCode()).isEqualTo("ATM_CASSETTE_DEPLETED");
    assertThat(low.totalCash()).isEqualByComparingTo("40");

    // Reject impossible explicit note commits exceeding cassette inventory
    assertThatThrownBy(() -> low.commitNotes(Map.of(new BigDecimal("20"), 5)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Impossible dispense");
  }
}
