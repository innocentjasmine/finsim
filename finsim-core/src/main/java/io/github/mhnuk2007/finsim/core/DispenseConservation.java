package io.github.mhnuk2007.finsim.core;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Enforces strict {@link BigDecimal} conservation ({@code requested == dispensed + unfulfilled})
 * and currency precision invariants for ATM cash dispense results (ADR 0002).
 */
public record DispenseConservation(
    BigDecimal requestedAmount,
    BigDecimal dispensedAmount,
    BigDecimal unfulfilledAmount,
    String currency,
    AtmDispenseStatus status) {

  private static final Pattern CURRENCY_PATTERN = Pattern.compile("[A-Z]{3}");
  private static final int MAX_SCALE = 8;

  public DispenseConservation {
    Objects.requireNonNull(requestedAmount, "requestedAmount");
    Objects.requireNonNull(dispensedAmount, "dispensedAmount");
    Objects.requireNonNull(unfulfilledAmount, "unfulfilledAmount");
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(status, "status");

    validateCurrencyAndPrecision(currency, requestedAmount, "requestedAmount");
    validateCurrencyAndPrecision(currency, dispensedAmount, "dispensedAmount");
    validateCurrencyAndPrecision(currency, unfulfilledAmount, "unfulfilledAmount");

    if (requestedAmount.signum() <= 0) {
      throw new IllegalArgumentException(
          "requestedAmount must be strictly positive: " + requestedAmount);
    }
    if (dispensedAmount.signum() < 0) {
      throw new IllegalArgumentException(
          "dispensedAmount must not be negative: " + dispensedAmount);
    }
    if (unfulfilledAmount.signum() < 0) {
      throw new IllegalArgumentException(
          "unfulfilledAmount must not be negative: " + unfulfilledAmount);
    }
    if (dispensedAmount.compareTo(requestedAmount) > 0) {
      throw new IllegalArgumentException(
          "dispensedAmount (%s) cannot exceed requestedAmount (%s)"
              .formatted(dispensedAmount.toPlainString(), requestedAmount.toPlainString()));
    }
    if (requestedAmount.compareTo(dispensedAmount.add(unfulfilledAmount)) != 0) {
      throw new IllegalArgumentException(
          "Conservation invariant violated: requested (%s) != dispensed (%s) + unfulfilled (%s)"
              .formatted(
                  requestedAmount.toPlainString(),
                  dispensedAmount.toPlainString(),
                  unfulfilledAmount.toPlainString()));
    }

    switch (status) {
      case DISPENSED -> {
        if (unfulfilledAmount.signum() != 0 || dispensedAmount.compareTo(requestedAmount) != 0) {
          throw new IllegalArgumentException(
              "DISPENSED status requires dispensedAmount == requestedAmount and unfulfilledAmount == 0");
        }
      }
      case PARTIALLY_DISPENSED -> {
        if (dispensedAmount.signum() <= 0 || unfulfilledAmount.signum() <= 0) {
          throw new IllegalArgumentException(
              "PARTIALLY_DISPENSED status requires 0 < dispensedAmount < requestedAmount");
        }
      }
      case NOT_DISPENSED -> {
        if (dispensedAmount.signum() != 0 || unfulfilledAmount.compareTo(requestedAmount) != 0) {
          throw new IllegalArgumentException(
              "NOT_DISPENSED status requires dispensedAmount == 0 and unfulfilledAmount == requestedAmount");
        }
      }
      case DIAGNOSTICS_PENDING -> {
        // Non-terminal physical state; caller queries GET /finsim/v1/atm/dispenses/{id}.
      }
    }
  }

  public static DispenseConservation parse(
      String requestedAmount,
      String dispensedAmount,
      String unfulfilledAmount,
      String currency,
      AtmDispenseStatus status) {
    return new DispenseConservation(
        parseDecimal(requestedAmount, "requestedAmount"),
        parseDecimal(dispensedAmount, "dispensedAmount"),
        parseDecimal(unfulfilledAmount, "unfulfilledAmount"),
        currency,
        status);
  }

  private static BigDecimal parseDecimal(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
    try {
      return new BigDecimal(raw.trim());
    } catch (NumberFormatException ex) {
      throw new IllegalArgumentException(field + " must be a valid decimal string: " + raw, ex);
    }
  }

  private static void validateCurrencyAndPrecision(
      String currency, BigDecimal amount, String field) {
    if (!CURRENCY_PATTERN.matcher(currency).matches()) {
      throw new IllegalArgumentException("currency must be three uppercase letters: " + currency);
    }
    if (amount.scale() > MAX_SCALE) {
      throw new IllegalArgumentException(
          field + " exceeds maximum decimal scale (" + MAX_SCALE + "): " + amount.scale());
    }
    try {
      Currency iso = Currency.getInstance(currency);
      int minorUnits = iso.getDefaultFractionDigits();
      if (minorUnits >= 0 && amount.signum() != 0) {
        int normalizedScale = Math.max(0, amount.stripTrailingZeros().scale());
        if (normalizedScale > minorUnits) {
          throw new IllegalArgumentException(
              "%s exceeds currency %s minor-unit precision (%d decimals): %s"
                  .formatted(field, currency, minorUnits, amount.toPlainString()));
        }
      }
    } catch (IllegalArgumentException ex) {
      if (ex.getMessage() != null && ex.getMessage().contains("minor-unit precision")) {
        throw ex;
      }
      throw new IllegalArgumentException("Unsupported ISO 4217 currency code: " + currency, ex);
    }
  }
}
