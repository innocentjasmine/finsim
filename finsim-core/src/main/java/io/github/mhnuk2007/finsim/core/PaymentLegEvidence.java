package io.github.mhnuk2007.finsim.core;

import java.util.Optional;

/** Contract checks shared by ordinary payment submissions and status lookups (ADR 0001). */
public interface PaymentLegEvidence {
  String transactionId();

  String direction();

  String status();

  String provenance();

  String reasonCode();

  /** ACCEPTED is a valid acknowledgement, but only COMPLETED confirms settlement. */
  static Optional<String> validationError(
      PaymentLegEvidence leg, String transactionId, String direction) {
    if (leg == null || leg.status() == null || leg.status().isBlank()) {
      return Optional.of("Participant returned an empty leg or missing status");
    }
    if (!transactionId.equals(leg.transactionId())) {
      return Optional.of("Participant leg transactionId mismatch");
    }
    if (!direction.equals(leg.direction())) {
      return Optional.of("Participant leg direction mismatch");
    }
    if (!"SYNTHETIC".equals(leg.provenance())) {
      return Optional.of("Participant leg requires SYNTHETIC provenance");
    }
    return switch (leg.status()) {
      case "COMPLETED", "ACCEPTED" -> Optional.empty();
      case "REJECTED" ->
          leg.reasonCode() == null || leg.reasonCode().isBlank()
              ? Optional.of("Rejected participant leg missing reasonCode")
              : Optional.empty();
      case "PENDING" -> Optional.of("Participant returned asynchronous status: PENDING");
      default -> Optional.of("Unrecognized participant leg status: " + leg.status());
    };
  }
}
