package io.github.mhnuk2007.finsim.samples.atm;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Synthetic cassette configuration and terminal identity for the sample ATM. */
@ConfigurationProperties(prefix = "atm")
public record AtmProperties(
    @DefaultValue("atm-01") String terminalId,
    @DefaultValue("USD") List<String> currencies,
    Map<BigDecimal, Integer> cassettes) {

  public AtmProperties {
    currencies = currencies == null ? List.of("USD") : List.copyOf(currencies);
    cassettes = cassettes == null ? Map.of() : Map.copyOf(cassettes);
  }
}
