package io.github.mhnuk2007.finsim.samples.atm;

import io.github.mhnuk2007.finsim.samples.atm.Contract.AtmDispenseRequest;
import io.github.mhnuk2007.finsim.samples.atm.Contract.AtmDispenseStatus;
import io.github.mhnuk2007.finsim.samples.atm.Contract.DispenseResult;
import io.github.mhnuk2007.finsim.samples.atm.Contract.ErrorBody;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Physical ATM cassette manager implementing the capability-gated {@code /finsim/v1/atm/*}
 * contract. Maintains denomination note counts strictly with {@link BigDecimal} and integer note
 * counts; never touches issuing-bank customer ledgers.
 */
@Service
public class AtmService {

  public record Outcome(int status, Object body) {}

  public record SampleFaultSpec(
      String mode, String partialAmount, Long delayMs, Integer pendingPolls) {}

  private record DispenseRecord(DispenseResult settledResult, int pendingPollsRemaining) {}

  private record Stored(AtmDispenseRequest request, Outcome outcome) {}

  private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");
  private static final Pattern AMOUNT_PATTERN = Pattern.compile("^\\d+(\\.\\d{1,8})?$");

  private final AtmProperties props;
  private final TreeMap<BigDecimal, Integer> cassettes = new TreeMap<>(Comparator.reverseOrder());
  private final Map<String, Stored> byIdempotencyKey = new HashMap<>();
  private final Map<String, DispenseRecord> dispensesByTx = new HashMap<>();
  private SampleFaultSpec armedFault;

  public AtmService(AtmProperties props) {
    this.props = props;
    resetCassettesInternal();
  }

  public AtmProperties properties() {
    return props;
  }

  /** Executes a physical dispense request idempotently per {@code Idempotency-Key}. */
  public synchronized Outcome dispense(String idempotencyKey, AtmDispenseRequest request) {
    if (idempotencyKey == null || idempotencyKey.length() < 8 || idempotencyKey.length() > 128) {
      return error(
          400,
          "MISSING_IDEMPOTENCY_KEY",
          "The Idempotency-Key header is required (8 to 128 characters).");
    }
    String problem = validate(request);
    if (problem != null) {
      return error(400, "INVALID_REQUEST", problem);
    }

    Stored previous = byIdempotencyKey.get(idempotencyKey);
    if (previous != null) {
      if (!previous.request().equals(request)) {
        return error(
            409,
            "IDEMPOTENCY_CONFLICT",
            "This Idempotency-Key was used with a different dispense request.");
      }
      int status = previous.outcome().status() == 201 ? 200 : previous.outcome().status();
      return new Outcome(status, previous.outcome().body());
    }

    // Same transactionId re-submitted under a different Idempotency-Key never double-dispenses cash
    DispenseRecord existingTx = dispensesByTx.get(request.transactionId());
    if (existingTx != null) {
      DispenseResult res = currentResult(existingTx);
      Outcome replay = new Outcome(200, res);
      byIdempotencyKey.put(idempotencyKey, new Stored(request, replay));
      return replay;
    }

    Outcome outcome = executeDispense(request);
    byIdempotencyKey.put(idempotencyKey, new Stored(request, outcome));
    return outcome;
  }

  /** Returns authoritative physical dispense status or empty (404) if never received. */
  public synchronized Optional<DispenseResult> status(String transactionId) {
    DispenseRecord record = dispensesByTx.get(transactionId);
    if (record == null) {
      return Optional.empty();
    }
    DispenseResult result = currentResult(record);
    if (record.pendingPollsRemaining() > 0) {
      dispensesByTx.put(
          transactionId,
          new DispenseRecord(record.settledResult(), record.pendingPollsRemaining() - 1));
    }
    return Optional.of(result);
  }

  /** Sample helper: returns physical cassette inventory and total cash remaining. */
  public synchronized Map<String, Object> cassetteSnapshot() {
    Map<String, Integer> denominations = new LinkedHashMap<>();
    BigDecimal total = BigDecimal.ZERO;
    for (Map.Entry<BigDecimal, Integer> e : cassettes.entrySet()) {
      denominations.put(e.getKey().toPlainString(), e.getValue());
      total = total.add(e.getKey().multiply(BigDecimal.valueOf(e.getValue())));
    }
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("terminalId", props.terminalId());
    snapshot.put("currencies", props.currencies());
    snapshot.put("totalCash", total.toPlainString());
    snapshot.put("denominations", denominations);
    snapshot.put("armedFault", armedFault);
    return snapshot;
  }

  public synchronized void reset() {
    resetCassettesInternal();
    byIdempotencyKey.clear();
    dispensesByTx.clear();
    armedFault = null;
  }

  public synchronized SampleFaultSpec armFault(SampleFaultSpec spec) {
    this.armedFault = spec;
    return spec;
  }

  private void resetCassettesInternal() {
    cassettes.clear();
    props.cassettes().forEach((denom, count) -> cassettes.put(denom.stripTrailingZeros(), count));
  }

  private Outcome executeDispense(AtmDispenseRequest req) {
    BigDecimal requested = new BigDecimal(req.money().amount());
    String zero = BigDecimal.ZERO.setScale(requested.scale()).toPlainString();
    SampleFaultSpec fault = this.armedFault;
    this.armedFault = null; // One-shot by default

    if (fault != null && fault.delayMs() != null && fault.delayMs() > 0) {
      try {
        Thread.sleep(fault.delayMs());
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    }

    String mode = fault != null && fault.mode() != null ? fault.mode().toUpperCase() : "NORMAL";
    switch (mode) {
      case "PRE_DISPENSE_FAILURE" -> {
        DispenseResult res =
            result(
                "DISPENSE_STATUS_CONFIRMED",
                req,
                zero,
                requested.toPlainString(),
                AtmDispenseStatus.NOT_DISPENSED,
                "ATM_HARDWARE_FAULT");
        dispensesByTx.put(req.transactionId(), new DispenseRecord(res, 0));
        return new Outcome(201, res);
      }
      case "CASSETTE_DEPLETED" -> {
        DispenseResult res =
            result(
                "DISPENSE_STATUS_CONFIRMED",
                req,
                zero,
                requested.toPlainString(),
                AtmDispenseStatus.NOT_DISPENSED,
                "ATM_CASSETTE_DEPLETED");
        dispensesByTx.put(req.transactionId(), new DispenseRecord(res, 0));
        return new Outcome(201, res);
      }
      case "PARTIAL_JAM", "POWER_LOSS_AFTER_PARTIAL" -> {
        BigDecimal partialTarget =
            fault != null && fault.partialAmount() != null && !fault.partialAmount().isBlank()
                ? new BigDecimal(fault.partialAmount().trim())
                : defaultPartialAmount(requested);
        Optional<Map<BigDecimal, Integer>> allocation = planDispense(partialTarget);
        if (allocation.isEmpty()
            || partialTarget.signum() <= 0
            || partialTarget.compareTo(requested) >= 0) {
          DispenseResult emptyFail =
              result(
                  "DISPENSE_STATUS_CONFIRMED",
                  req,
                  zero,
                  requested.toPlainString(),
                  AtmDispenseStatus.NOT_DISPENSED,
                  "ATM_CASSETTE_DEPLETED");
          dispensesByTx.put(req.transactionId(), new DispenseRecord(emptyFail, 0));
          return new Outcome(201, emptyFail);
        }
        BigDecimal dispensed = commitNotes(allocation.get()).setScale(requested.scale());
        BigDecimal unfulfilled = requested.subtract(dispensed).setScale(requested.scale());
        DispenseResult settled =
            result(
                "DISPENSE_STATUS_CONFIRMED",
                req,
                dispensed.toPlainString(),
                unfulfilled.toPlainString(),
                AtmDispenseStatus.PARTIALLY_DISPENSED,
                "ATM_HARDWARE_FAULT");
        int pendingPolls =
            "POWER_LOSS_AFTER_PARTIAL".equals(mode)
                ? (fault != null && fault.pendingPolls() != null ? fault.pendingPolls() : 1)
                : 0;
        DispenseRecord record = new DispenseRecord(settled, pendingPolls);
        dispensesByTx.put(req.transactionId(), record);
        return new Outcome(201, pendingPolls > 0 ? currentResult(record) : settled);
      }
      default -> {
        Optional<Map<BigDecimal, Integer>> full = planDispense(requested);
        if (full.isEmpty()) {
          DispenseResult depleted =
              result(
                  "DISPENSE_STATUS_CONFIRMED",
                  req,
                  zero,
                  requested.toPlainString(),
                  AtmDispenseStatus.NOT_DISPENSED,
                  "ATM_CASSETTE_DEPLETED");
          dispensesByTx.put(req.transactionId(), new DispenseRecord(depleted, 0));
          return new Outcome(201, depleted);
        }
        BigDecimal dispensed = commitNotes(full.get()).setScale(requested.scale());
        BigDecimal unfulfilled = requested.subtract(dispensed).setScale(requested.scale());
        DispenseResult confirmed =
            result(
                "DISPENSE_STATUS_CONFIRMED",
                req,
                dispensed.toPlainString(),
                unfulfilled.toPlainString(),
                AtmDispenseStatus.DISPENSED,
                null);
        dispensesByTx.put(req.transactionId(), new DispenseRecord(confirmed, 0));
        return new Outcome(201, confirmed);
      }
    }
  }

  private DispenseResult currentResult(DispenseRecord record) {
    if (record.pendingPollsRemaining() <= 0) {
      return record.settledResult();
    }
    DispenseResult s = record.settledResult();
    return new DispenseResult(
        "DISPENSE_DIAGNOSTICS_PENDING",
        s.terminalId(),
        s.transactionId(),
        s.currency(),
        s.requestedAmount(),
        "0.00",
        s.requestedAmount(),
        AtmDispenseStatus.DIAGNOSTICS_PENDING,
        s.reasonCode(),
        "SYNTHETIC");
  }

  private BigDecimal defaultPartialAmount(BigDecimal requested) {
    for (Map.Entry<BigDecimal, Integer> e : cassettes.entrySet()) {
      if (e.getValue() > 0 && e.getKey().compareTo(requested) < 0) {
        return e.getKey();
      }
    }
    return BigDecimal.ZERO;
  }

  private Optional<Map<BigDecimal, Integer>> planDispense(BigDecimal target) {
    if (target.signum() <= 0) {
      return Optional.empty();
    }
    BigDecimal remaining = target;
    Map<BigDecimal, Integer> allocation = new LinkedHashMap<>();
    for (Map.Entry<BigDecimal, Integer> entry : cassettes.entrySet()) {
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
    return remaining.signum() == 0 ? Optional.of(allocation) : Optional.empty();
  }

  private BigDecimal commitNotes(Map<BigDecimal, Integer> allocation) {
    BigDecimal sum = BigDecimal.ZERO;
    for (Map.Entry<BigDecimal, Integer> entry : allocation.entrySet()) {
      BigDecimal denom = entry.getKey();
      int take = entry.getValue();
      cassettes.computeIfPresent(denom, (k, v) -> v - take);
      sum = sum.add(denom.multiply(BigDecimal.valueOf(take)));
    }
    return sum;
  }

  private String validate(AtmDispenseRequest req) {
    if (req == null) {
      return "Request body is required.";
    }
    if (req.transactionId() == null || req.transactionId().isBlank()) {
      return "transactionId is required.";
    }
    if (req.transactionId().length() > 60) {
      return "transactionId must not exceed 60 characters.";
    }
    if (req.terminalId() == null || !req.terminalId().equals(props.terminalId())) {
      return "terminalId must match configured ATM terminal '" + props.terminalId() + "'.";
    }
    if (req.money() == null || req.money().amount() == null || req.money().currency() == null) {
      return "money.amount and money.currency are required.";
    }
    if (!CURRENCY_PATTERN.matcher(req.money().currency()).matches()
        || !props.currencies().contains(req.money().currency())) {
      return "Unsupported currency: " + req.money().currency();
    }
    if (!AMOUNT_PATTERN.matcher(req.money().amount()).matches()) {
      return "amount must be a positive decimal string with up to 8 decimal places.";
    }
    BigDecimal amt = new BigDecimal(req.money().amount());
    if (amt.signum() <= 0) {
      return "amount must be strictly positive.";
    }
    int minorUnits = Currency.getInstance(req.money().currency()).getDefaultFractionDigits();
    if (minorUnits >= 0 && Math.max(0, amt.stripTrailingZeros().scale()) > minorUnits) {
      return "amount exceeds currency minor-unit precision.";
    }
    if (req.reference() == null || req.reference().isBlank() || req.reference().length() > 140) {
      return "reference is required (1 to 140 characters).";
    }
    if (!"SYNTHETIC".equals(req.provenance())) {
      return "provenance must be SYNTHETIC.";
    }
    return null;
  }

  private DispenseResult result(
      String eventType,
      AtmDispenseRequest req,
      String dispensed,
      String unfulfilled,
      AtmDispenseStatus status,
      String reasonCode) {
    return new DispenseResult(
        eventType,
        props.terminalId(),
        req.transactionId(),
        req.money().currency(),
        req.money().amount(),
        dispensed,
        unfulfilled,
        status,
        reasonCode,
        "SYNTHETIC");
  }

  private static Outcome error(int status, String code, String message) {
    return new Outcome(status, new ErrorBody(code, message));
  }
}
