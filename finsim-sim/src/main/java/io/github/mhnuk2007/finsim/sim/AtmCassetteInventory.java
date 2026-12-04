package io.github.mhnuk2007.finsim.sim;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Physical ATM cash cassette inventory tracking denomination note counts using exact {@link
 * BigDecimal} arithmetic (never {@code double} or {@code float}).
 */
public final class AtmCassetteInventory {

  private final String currency;
  private final TreeMap<BigDecimal, Integer> counts = new TreeMap<>(Comparator.reverseOrder());

  public AtmCassetteInventory(String currency, Map<BigDecimal, Integer> initialCounts) {
    if (currency == null || !currency.matches("[A-Z]{3}")) {
      throw new IllegalArgumentException("currency must be three uppercase letters: " + currency);
    }
    Objects.requireNonNull(initialCounts, "initialCounts must not be null");
    this.currency = currency;
    for (Map.Entry<BigDecimal, Integer> entry : initialCounts.entrySet()) {
      BigDecimal denom = entry.getKey();
      Integer count = entry.getValue();
      if (denom == null || denom.signum() <= 0) {
        throw new IllegalArgumentException("Denomination must be strictly positive: " + denom);
      }
      if (count == null || count < 0) {
        throw new IllegalArgumentException("Note count must not be negative: " + count);
      }
      counts.merge(denom.stripTrailingZeros(), count, Integer::sum);
    }
  }

  public static AtmCassetteInventory defaultUsd() {
    return new AtmCassetteInventory(
        "USD",
        Map.of(
            new BigDecimal("100"), 10,
            new BigDecimal("50"), 20,
            new BigDecimal("20"), 50,
            new BigDecimal("10"), 50,
            new BigDecimal("5"), 20,
            new BigDecimal("1"), 50));
  }

  public synchronized String currency() {
    return currency;
  }

  public synchronized BigDecimal totalCash() {
    BigDecimal total = BigDecimal.ZERO;
    for (Map.Entry<BigDecimal, Integer> entry : counts.entrySet()) {
      total = total.add(entry.getKey().multiply(BigDecimal.valueOf(entry.getValue())));
    }
    return total;
  }

  public synchronized Map<BigDecimal, Integer> snapshotCounts() {
    Map<BigDecimal, Integer> view = new LinkedHashMap<>();
    counts.forEach((denom, count) -> view.put(denom, count));
    return Collections.unmodifiableMap(view);
  }

  /**
   * Computes a greedy note allocation for {@code targetAmount} from current cassette stock without
   * mutating inventory. Returns empty if exact notes cannot be assembled from remaining notes.
   */
  public synchronized Optional<Map<BigDecimal, Integer>> planDispense(BigDecimal targetAmount) {
    Objects.requireNonNull(targetAmount, "targetAmount must not be null");
    if (targetAmount.signum() < 0) {
      throw new IllegalArgumentException("targetAmount must not be negative: " + targetAmount);
    }
    if (targetAmount.signum() == 0) {
      return Optional.of(Map.of());
    }
    if (targetAmount.compareTo(totalCash()) > 0) {
      return Optional.empty();
    }
    BigDecimal remaining = targetAmount;
    Map<BigDecimal, Integer> allocation = new LinkedHashMap<>();
    for (Map.Entry<BigDecimal, Integer> entry : counts.entrySet()) {
      BigDecimal denom = entry.getKey();
      int available = entry.getValue();
      if (available <= 0 || remaining.compareTo(denom) < 0) {
        continue;
      }
      int needed = remaining.divideToIntegralValue(denom).intValueExact();
      int take = Math.min(available, needed);
      if (take > 0) {
        allocation.put(denom, take);
        remaining = remaining.subtract(denom.multiply(BigDecimal.valueOf(take)));
      }
    }
    return remaining.signum() == 0
        ? Optional.of(Collections.unmodifiableMap(allocation))
        : Optional.empty();
  }

  /**
   * Commits an explicit physically dispensed note breakdown, decrementing note counts atomically.
   * Throws {@link IllegalStateException} if requested note counts exceed available inventory.
   */
  public synchronized BigDecimal commitNotes(Map<BigDecimal, Integer> dispensedNotes) {
    Objects.requireNonNull(dispensedNotes, "dispensedNotes must not be null");
    BigDecimal total = BigDecimal.ZERO;
    for (Map.Entry<BigDecimal, Integer> entry : dispensedNotes.entrySet()) {
      BigDecimal normalizedDenom = entry.getKey().stripTrailingZeros();
      int take = entry.getValue() != null ? entry.getValue() : 0;
      if (take < 0) {
        throw new IllegalArgumentException("Dispensed note count cannot be negative: " + take);
      }
      int available = counts.getOrDefault(normalizedDenom, 0);
      if (take > available) {
        throw new IllegalStateException(
            "Impossible dispense of %d x %s notes: only %d available in cassette"
                .formatted(take, normalizedDenom.toPlainString(), available));
      }
      total = total.add(normalizedDenom.multiply(BigDecimal.valueOf(take)));
    }
    for (Map.Entry<BigDecimal, Integer> entry : dispensedNotes.entrySet()) {
      BigDecimal normalizedDenom = entry.getKey().stripTrailingZeros();
      int take = entry.getValue() != null ? entry.getValue() : 0;
      if (take > 0) {
        counts.computeIfPresent(normalizedDenom, (k, v) -> v - take);
      }
    }
    return total;
  }

  /**
   * Picks a deterministic non-zero partial note allocation strictly less than {@code
   * requestedAmount} from current cassette stock using {@code random}, returning empty if no
   * smaller non-zero allocation is possible.
   */
  public synchronized Optional<Map<BigDecimal, Integer>> planDeterministicPartialJam(
      BigDecimal requestedAmount, DeterministicRandom random) {
    Objects.requireNonNull(requestedAmount, "requestedAmount");
    Objects.requireNonNull(random, "random");
    Optional<Map<BigDecimal, Integer>> full = planDispense(requestedAmount);
    if (full.isPresent()) {
      Map<BigDecimal, Integer> partial = new LinkedHashMap<>();
      BigDecimal sum = BigDecimal.ZERO;
      for (Map.Entry<BigDecimal, Integer> e : full.get().entrySet()) {
        int take =
            e.getValue() > 1 ? 1 + random.nextInt(e.getValue()) : (partial.isEmpty() ? 1 : 0);
        if (take > 0) {
          BigDecimal candidate = sum.add(e.getKey().multiply(BigDecimal.valueOf(take)));
          if (candidate.compareTo(requestedAmount) < 0) {
            partial.put(e.getKey(), take);
            sum = candidate;
          }
        }
      }
      if (sum.signum() > 0 && sum.compareTo(requestedAmount) < 0) {
        return Optional.of(Collections.unmodifiableMap(partial));
      }
    }
    // Fallback: pick any single available note strictly smaller than requestedAmount
    for (Map.Entry<BigDecimal, Integer> entry : counts.entrySet()) {
      if (entry.getValue() > 0 && entry.getKey().compareTo(requestedAmount) < 0) {
        return Optional.of(Map.of(entry.getKey(), 1));
      }
    }
    return Optional.empty();
  }
}
