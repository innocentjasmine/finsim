package io.github.mhnuk2007.finsim.samples.atm;

import java.util.List;

/**
 * Wire types of the {@code /finsim/v1/atm/*} contract (ADR 0002), written independently of FinSim's
 * internal modules.
 */
public final class Contract {

  private Contract() {}

  /** Participants never return UNKNOWN; unsettled hardware states report DIAGNOSTICS_PENDING. */
  public enum AtmDispenseStatus {
    DISPENSED,
    PARTIALLY_DISPENSED,
    NOT_DISPENSED,
    DIAGNOSTICS_PENDING
  }

  public record MoneyDto(String amount, String currency) {}

  public record AtmDispenseRequest(
      String transactionId,
      String terminalId,
      MoneyDto money,
      String reference,
      String provenance) {}

  public record DispenseResult(
      String eventType,
      String terminalId,
      String transactionId,
      String currency,
      String requestedAmount,
      String dispensedAmount,
      String unfulfilledAmount,
      AtmDispenseStatus status,
      String reasonCode,
      String provenance) {}

  public record ErrorBody(String code, String message) {}

  public record Health(String status, List<String> contractVersions) {}

  public record Capabilities(
      String institutionType, List<String> capabilities, List<String> currencies) {}
}
