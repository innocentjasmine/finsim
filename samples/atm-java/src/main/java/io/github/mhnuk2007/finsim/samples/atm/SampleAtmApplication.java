package io.github.mhnuk2007.finsim.samples.atm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * An independent synthetic ATM terminal implementing the FinSim {@code /finsim/v1/atm/*} contract.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SampleAtmApplication {

  public static void main(String[] args) {
    SpringApplication.run(SampleAtmApplication.class, args);
  }
}
