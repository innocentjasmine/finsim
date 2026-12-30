package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AccountBalanceView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.InsufficientAvailableBalanceException;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class HoldProtectionIntegrationTests {

  private static final Instant T0 = Instant.parse("2026-12-26T00:00:00Z");

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_holds")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private LedgerService ledgerService;

  @Test
  @DisplayName(
      "Issue #344: protects reserved authorization holds from ordinary debits while allowing capture and clearing overdrafts")
  void protectsHoldsFromOrdinaryDebits() {
    String runId = "run-344-" + UUID.randomUUID();
    AccountRef customer = AccountRef.of("bank-a", "ACC-HOLD-1");
    AccountRef merchant = AccountRef.of("bank-b", "MERCH-1");

    ledgerService.postOpeningBalances(
        runId,
        "opening-" + runId,
        T0,
        null,
        List.of(new OpeningBalanceAllocation(customer, Money.of("1000.00", "USD"))));

    AccountBalanceView held = ledgerService.placeHold(runId, customer, Money.of("900.00", "USD"));
    assertThat(held.settledBalance()).isEqualByComparingTo("1000.00");
    assertThat(held.reservedBalance()).isEqualByComparingTo("900.00");
    assertThat(held.availableBalance()).isEqualByComparingTo("100.00");

    // Pre-dispatch guard rejects unaffordable debit (200 > 100 available)
    assertThatThrownBy(
            () -> ledgerService.assertHoldSafeForDebit(runId, customer, Money.of("200.00", "USD")))
        .isInstanceOf(InsufficientAvailableBalanceException.class);

    // Affordable debit (100 <= 100 available) passes pre-dispatch guard
    assertThatCode(
            () -> ledgerService.assertHoldSafeForDebit(runId, customer, Money.of("100.00", "USD")))
        .doesNotThrowAnyException();

    // Direct STANDARD journal debiting 200 is also blocked atomically under row lock
    assertThatThrownBy(
            () ->
                ledgerService.postEntry(
                    new PostJournalCommand(
                        runId,
                        "tx-344-over-" + UUID.randomUUID(),
                        "idem-344-over-" + UUID.randomUUID(),
                        JournalEntryType.STANDARD,
                        null,
                        null,
                        T0,
                        "Attempt to consume reserved funds",
                        List.of(
                            new PostingLine(
                                customer, PostingDirection.DEBIT, Money.of("200.00", "USD")),
                            new PostingLine(
                                merchant, PostingDirection.CREDIT, Money.of("200.00", "USD"))))))
        .isInstanceOf(InsufficientAvailableBalanceException.class);

    AccountBalanceView unchanged =
        ledgerService.findAccountBalance(runId, customer, "USD").orElseThrow();
    assertThat(unchanged.settledBalance()).isEqualByComparingTo("1000.00");
    assertThat(unchanged.reservedBalance()).isEqualByComparingTo("900.00");
    assertThat(unchanged.availableBalance()).isEqualByComparingTo("100.00");

    // Legitimate capture consuming its own hold succeeds
    ledgerService.captureHold(
        runId,
        customer,
        merchant,
        Money.of("900.00", "USD"),
        null,
        "tx-344-cap-" + UUID.randomUUID(),
        "idem-344-cap-" + UUID.randomUUID(),
        T0,
        "Valid capture of own hold");

    AccountBalanceView afterCapture =
        ledgerService.findAccountBalance(runId, customer, "USD").orElseThrow();
    assertThat(afterCapture.settledBalance()).isEqualByComparingTo("100.00");
    assertThat(afterCapture.reservedBalance()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(afterCapture.availableBalance()).isEqualByComparingTo("100.00");

    // Clearing accounts may legitimately go negative
    assertThatCode(
            () ->
                ledgerService.postEntry(
                    new PostJournalCommand(
                        runId,
                        "tx-344-clr-" + UUID.randomUUID(),
                        "idem-344-clr-" + UUID.randomUUID(),
                        JournalEntryType.STANDARD,
                        null,
                        null,
                        T0,
                        "Legitimate clearing movement",
                        List.of(
                            new PostingLine(
                                LedgerService.TRANSFER_CLEARING,
                                PostingDirection.DEBIT,
                                Money.of("50.00", "USD")),
                            new PostingLine(
                                merchant, PostingDirection.CREDIT, Money.of("50.00", "USD"))))))
        .doesNotThrowAnyException();

    AccountBalanceView clearing =
        ledgerService
            .findAccountBalance(runId, LedgerService.TRANSFER_CLEARING, "USD")
            .orElseThrow();
    assertThat(clearing.settledBalance()).isEqualByComparingTo("-50.00");
  }
}
