package io.github.mhnuk2007.finsim.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DispenseConservationTest {

  @Test
  void acceptsValidDispenseConservationOutcomes() {
    DispenseConservation full =
        DispenseConservation.parse("200.00", "200.00", "0.00", "USD", AtmDispenseStatus.DISPENSED);
    assertThat(full.status().isAuthoritative()).isTrue();
    assertThat(full.requestedAmount()).isEqualByComparingTo("200.00");

    DispenseConservation partial =
        DispenseConservation.parse(
            "200.00", "80.00", "120.00", "USD", AtmDispenseStatus.PARTIALLY_DISPENSED);
    assertThat(partial.dispensedAmount()).isEqualByComparingTo("80.00");
    assertThat(partial.unfulfilledAmount()).isEqualByComparingTo("120.00");

    DispenseConservation none =
        DispenseConservation.parse(
            "200.00", "0.00", "200.00", "USD", AtmDispenseStatus.NOT_DISPENSED);
    assertThat(none.unfulfilledAmount()).isEqualByComparingTo("200.00");

    DispenseConservation pending =
        DispenseConservation.parse(
            "200.00", "0.00", "200.00", "USD", AtmDispenseStatus.DIAGNOSTICS_PENDING);
    assertThat(pending.status().isAuthoritative()).isFalse();
  }

  @Test
  void rejectsNegativeOverdispensedConservationMismatchAndPrecisionViolations() {
    assertThatThrownBy(
            () ->
                DispenseConservation.parse(
                    "200.00", "-10.00", "210.00", "USD", AtmDispenseStatus.PARTIALLY_DISPENSED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("negative");

    assertThatThrownBy(
            () ->
                DispenseConservation.parse(
                    "200.00", "220.00", "0.00", "USD", AtmDispenseStatus.DISPENSED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exceed");

    assertThatThrownBy(
            () ->
                DispenseConservation.parse(
                    "200.00", "80.00", "100.00", "USD", AtmDispenseStatus.PARTIALLY_DISPENSED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conservation invariant violated");

    assertThatThrownBy(
            () ->
                DispenseConservation.parse(
                    "200.00", "80.123", "119.877", "USD", AtmDispenseStatus.PARTIALLY_DISPENSED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("minor-unit precision");

    assertThatThrownBy(
            () ->
                DispenseConservation.parse(
                    "200.00", "80.00", "120.00", "USD", AtmDispenseStatus.DISPENSED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("DISPENSED");
  }
}
