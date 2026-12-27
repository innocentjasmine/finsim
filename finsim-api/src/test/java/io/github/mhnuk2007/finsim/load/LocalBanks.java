package io.github.mhnuk2007.finsim.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** A bank accepts one financial effect per delivery key. Status reads see only applied legs. */
final class LocalBanks extends ParticipantClient {
  private final Map<String, LegRequestPayload> effects = new ConcurrentHashMap<>();
  private final Map<String, Integer> calls = new ConcurrentHashMap<>();

  void reset() {
    effects.clear();
    calls.clear();
  }

  @Override
  public PaymentCallOutcome applyLeg(String url, String key, LegRequestPayload leg) {
    String scoped = url + "/" + key;
    calls.merge(scoped, 1, Integer::sum);
    var previous = effects.putIfAbsent(scoped, leg);
    if (previous != null && !previous.equals(leg))
      throw new AssertionError("Conflicting leg " + key);
    return PaymentCallOutcome.completed(key);
  }

  @Override
  public Optional<LegResponsePayload> queryLegStatus(String url, String id, String direction) {
    String key = id + "-" + direction.toLowerCase(java.util.Locale.ROOT);
    if (!effects.containsKey(url + "/" + key)) return Optional.empty();
    return Optional.of(new LegResponsePayload(id, direction, "COMPLETED", null, key, "SYNTHETIC"));
  }

  void verify(int count) {
    assertThat(effects).hasSize(2 * count);
  }

  void verifyLeg(String id, String direction, String bank, String account, int deliveries) {
    String key =
        PaymentLoad.url(bank) + "/" + id + "-" + direction.toLowerCase(java.util.Locale.ROOT);
    assertThat(calls.get(key)).as(key).isEqualTo(deliveries);
    var leg = effects.get(key);
    assertThat(leg.transactionId()).isEqualTo(id);
    assertThat(leg.direction()).isEqualTo(direction);
    assertThat(leg.accountReference()).isEqualTo(account);
    assertThat(leg.money().currency()).isEqualTo("USD");
    assertThat(new BigDecimal(leg.money().amount())).isEqualByComparingTo("0.01");
  }
}
