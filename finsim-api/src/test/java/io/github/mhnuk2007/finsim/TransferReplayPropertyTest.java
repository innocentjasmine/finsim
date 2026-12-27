package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.JournalPostingView;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.IdempotencyConflictException;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.BeforeProperty;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Issue #378: only the outbound banks are simulated. The run, transfer and ledger are persisted.
 */
class TransferReplayPropertyTest {
  private static final String KEY = "replay-property";
  private static final AccountRef FROM = AccountRef.of("bank-a", "ACC-1");
  private static final AccountRef TO = AccountRef.of("bank-b", "ACC-2");

  private ConfigurableApplicationContext context;

  // jqwik owns the test lifecycle. Start one application and isolate each try in a fresh run.
  @BeforeProperty
  void start() {
    context =
        SpringApplication.from(FinSimApplication::main)
            .with(TestcontainersConfiguration.class, ParticipantConfig.class)
            .run("--server.port=0")
            .getApplicationContext();
  }

  @AfterProperty
  void stop() {
    context.close();
  }

  enum Retry {
    EXACT,
    EQUIVALENT,
    CHANGED_AMOUNT,
    CHANGED_REFERENCE
  }

  @Property(tries = 40)
  void idempotentReplayPreservesBalances(
      @ForAll @IntRange(min = 1, max = 50000) int cents,
      @ForAll @Size(max = 5) List<Retry> retries) {
    String run =
        context.getBean(SimulationLifecycleService.class).resetToBaseline().simulationRunId();
    var transfers = context.getBean(TransferService.class);
    var ledger = context.getBean(LedgerService.class);
    var banks = context.getBean(RecordingBanks.class);
    banks.legs.clear();

    BigDecimal amount = BigDecimal.valueOf(cents, 2);
    BigDecimal sender = balance(ledger, run, FROM).subtract(amount);
    BigDecimal recipient = balance(ledger, run, TO).add(amount);
    var original = transfers.executeTransfer("sandbox", KEY, request(amount, "order"));
    assertThat(original.isReplay()).isFalse();
    assertThat(original.transfer().getState()).isEqualTo(TransferState.COMPLETED);
    String id = original.transfer().getId();
    assertThat(id).isNotBlank();
    var journal = ledger.listEntriesForTransaction(run, id);
    assertThat(journal).hasSize(1);
    assertThat(journal.getFirst().idempotencyKey()).isEqualTo(id + ":settle");
    var postings = journal.getFirst().postings();
    assertThat(postings)
        .extracting(JournalPostingView::account, JournalPostingView::direction)
        .containsExactly(tuple(FROM, PostingDirection.DEBIT), tuple(TO, PostingDirection.CREDIT));
    assertThat(postings)
        .allSatisfy(
            p -> {
              assertThat(p.currency()).isEqualTo("USD");
              assertThat(p.amount()).isEqualByComparingTo(amount);
            });
    banks.assertSinglePayment(id, amount);
    assertBalances(ledger, run, sender, recipient);

    // Even the smallest shrunk example must replay, conflict and successfully replay again.
    var sequence = new ArrayList<>(retries);
    sequence.add(Retry.EQUIVALENT);
    sequence.add(Retry.CHANGED_AMOUNT);
    sequence.add(Retry.EXACT);
    for (Retry retry : sequence) {
      var payload =
          switch (retry) {
            case EXACT -> request(amount, "order");
            case EQUIVALENT -> request(amount.setScale(8), "order");
            case CHANGED_AMOUNT -> request(amount.add(new BigDecimal("0.00000001")), "order");
            case CHANGED_REFERENCE -> request(amount, "edited");
          };
      if (retry == Retry.CHANGED_AMOUNT || retry == Retry.CHANGED_REFERENCE) {
        assertThatThrownBy(() -> transfers.executeTransfer("sandbox", KEY, payload))
            .isInstanceOf(IdempotencyConflictException.class);
      } else {
        var replay = transfers.executeTransfer("sandbox", KEY, payload);
        assertThat(replay.isReplay()).isTrue();
        assertThat(replay.transfer().getId()).isEqualTo(id);
        assertThat(replay.transfer().getState()).isEqualTo(TransferState.COMPLETED);
      }
      banks.assertSinglePayment(id, amount);
      assertBalances(ledger, run, sender, recipient);
      assertThat(ledger.listEntriesForTransaction(run, id)).isEqualTo(journal);
    }
  }

  private static CreateTransferRequest request(BigDecimal amount, String reference) {
    return new CreateTransferRequest(
        new AccountRefDto(FROM.institutionId(), FROM.accountReference()),
        new AccountRefDto(TO.institutionId(), TO.accountReference()),
        new MoneyDto(amount.toPlainString(), "USD"),
        reference);
  }

  private static BigDecimal balance(LedgerService ledger, String run, AccountRef account) {
    return ledger.findAccountBalance(run, account, "USD").orElseThrow().settledBalance();
  }

  private static void assertBalances(
      LedgerService ledger, String run, BigDecimal sender, BigDecimal recipient) {
    assertThat(balance(ledger, run, FROM)).isEqualByComparingTo(sender);
    assertThat(balance(ledger, run, TO)).isEqualByComparingTo(recipient);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ParticipantConfig {
    @Bean
    @Primary
    RecordingBanks banks() {
      return new RecordingBanks();
    }
  }

  // Deliberately accept every call so a duplicate dispatch cannot be hidden by bank deduplication.
  static class RecordingBanks extends ParticipantClient {
    private final List<LegRequestPayload> legs = new ArrayList<>();

    @Override
    public PaymentCallOutcome applyLeg(String baseUrl, String key, LegRequestPayload leg) {
      legs.add(leg);
      return PaymentCallOutcome.completed(key);
    }

    void assertSinglePayment(String id, BigDecimal amount) {
      assertThat(legs)
          .extracting(LegRequestPayload::direction, LegRequestPayload::accountReference)
          .containsExactly(
              tuple("DEBIT", FROM.accountReference()), tuple("CREDIT", TO.accountReference()));
      assertThat(legs)
          .allSatisfy(
              leg -> {
                assertThat(leg.transactionId()).isEqualTo(id);
                assertThat(leg.money().currency()).isEqualTo("USD");
                assertThat(new BigDecimal(leg.money().amount())).isEqualByComparingTo(amount);
              });
    }
  }
}
