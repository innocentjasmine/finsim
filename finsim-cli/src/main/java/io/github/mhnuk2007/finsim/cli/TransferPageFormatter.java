package io.github.mhnuk2007.finsim.cli;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Human-readable view of one transfer page, in the order returned by the API. */
final class TransferPageFormatter {
  private TransferPageFormatter() {}

  static String format(String body) {
    Map<?, ?> page = object(ContractJson.parse(body));
    if (!(page.get("items") instanceof List<?> items)) {
      throw new IllegalArgumentException("Expected transfer items.");
    }
    StringBuilder output = new StringBuilder();
    output
        .append("Transfers (total ")
        .append(number(page, "total"))
        .append(", limit ")
        .append(number(page, "limit"))
        .append(", offset ")
        .append(number(page, "offset"))
        .append(")");
    if (items.isEmpty()) {
      return output.append(System.lineSeparator()).append("No transfers found.").toString();
    }
    for (Object item : items) {
      Map<?, ?> transfer = object(item);
      Map<?, ?> money = object(transfer.get("money"));
      Map<?, ?> from = object(transfer.get("from"));
      Map<?, ?> to = object(transfer.get("to"));
      output
          .append(System.lineSeparator())
          .append(string(transfer, "transactionId"))
          .append("  ")
          .append(string(transfer, "state"))
          .append("  network=")
          .append(string(transfer, "networkId"))
          .append("  ")
          .append(string(from, "institutionId"))
          .append(" -> ")
          .append(string(to, "institutionId"))
          .append("  ")
          .append(string(money, "amount"))
          .append(" ")
          .append(string(money, "currency"));
    }
    return output.toString();
  }

  private static Map<?, ?> object(Object value) {
    if (value instanceof Map<?, ?> map) return map;
    throw new IllegalArgumentException("Expected a transfer page object.");
  }

  private static String string(Map<?, ?> object, String key) {
    if (object.get(key) instanceof String value) return value;
    throw new IllegalArgumentException("Expected string field: " + key);
  }

  private static String number(Map<?, ?> object, String key) {
    if (object.get(key) instanceof BigDecimal value) return value.toPlainString();
    throw new IllegalArgumentException("Expected numeric field: " + key);
  }
}
