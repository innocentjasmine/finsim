package io.github.mhnuk2007.finsim.load;

import static io.github.mhnuk2007.finsim.core.PostingDirection.CREDIT;
import static io.github.mhnuk2007.finsim.core.PostingDirection.DEBIT;
import static io.github.mhnuk2007.finsim.ledger.LedgerService.FIXTURE_EQUITY;

import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.JournalEntryView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.ledger.internal.AccountRepository;
import io.github.mhnuk2007.finsim.ledger.internal.JournalEntryRepository;
import io.github.mhnuk2007.finsim.ledger.internal.JournalPostingRepository;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Test-only ledger for the lifecycle harness. Both reset and restore submit OPENING commands. */
final class OpeningBatches extends LedgerService {
  private final int limit;

  OpeningBatches(ApplicationContext app, int limit) {
    super(
        app.getBean(AccountRepository.class),
        app.getBean(JournalEntryRepository.class),
        app.getBean(JournalPostingRepository.class),
        app.getBean(VirtualClock.class),
        app.getBean(Clock.class),
        app.getBean(PlatformTransactionManager.class),
        app.getBean(JdbcTemplate.class));
    if (limit < 0) throw new IllegalArgumentException("Negative opening batch size");
    this.limit = limit;
  }

  @Override
  public JournalEntryView postEntry(PostJournalCommand command) {
    if (command.entryType() != JournalEntryType.OPENING
        || !TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Expected an opening within a lifecycle transaction");
    }
    if (limit == 0) return super.postEntry(command);
    var accounts =
        command.postings().stream().filter(p -> !p.account().equals(FIXTURE_EQUITY)).toList();
    if (accounts.size() <= limit) return super.postEntry(command);
    JournalEntryView last = null;
    for (int start = 0; start < accounts.size(); start += limit) {
      var lines = balanced(accounts.subList(start, Math.min(start + limit, accounts.size())));
      String suffix = String.format(Locale.ROOT, "-batch-%03d", start / limit);
      last =
          super.postEntry(
              new PostJournalCommand(
                  command.simulationRunId(),
                  command.transactionId() + suffix,
                  command.idempotencyKey() + suffix,
                  command.entryType(),
                  null,
                  command.scenarioSeed(),
                  command.virtualTimestamp(),
                  command.description(),
                  lines));
    }
    // Lifecycle callers discard the return value. Never publish this as a general ledger bean.
    return last;
  }

  private static List<PostingLine> balanced(List<PostingLine> accounts) {
    var lines = new ArrayList<>(accounts);
    var net = new LinkedHashMap<String, BigDecimal>();
    for (var p : accounts) {
      var amount = p.money().amount();
      net.merge(
          p.money().currency(),
          p.direction() == CREDIT ? amount : amount.negate(),
          BigDecimal::add);
    }
    net.forEach(
        (currency, amount) -> {
          if (amount.signum() != 0)
            lines.add(
                new PostingLine(
                    FIXTURE_EQUITY,
                    amount.signum() > 0 ? DEBIT : CREDIT,
                    new Money(amount.abs(), currency)));
        });
    return lines;
  }
}
