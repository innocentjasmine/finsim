package io.github.mhnuk2007.finsim.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.load.PaymentLoad.Sample;
import io.github.mhnuk2007.finsim.load.PaymentLoad.Work;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reject corrupt samples, including effects on inactive runs that an active-run audit cannot see.
 */
final class LoadChecks {
  private final JdbcTemplate sql;
  private final LedgerService ledger;
  private static final AccountRef A = AccountRef.of("bank-a", "ACC-1");
  private static final AccountRef B = AccountRef.of("bank-b", "ACC-2");
  private static final AccountRef C = AccountRef.of("bank-b", "ACC-3");
  private static final AccountRef D = AccountRef.of("bank-a", "ACC-4");

  LoadChecks(JdbcTemplate sql, LedgerService ledger) {
    this.sql = sql;
    this.ledger = ledger;
    sql.execute("create extension pg_stat_statements");
    sql.execute("create table load_guard (run text not null)");
    sql.execute(
        """
        create function check_load_run() returns trigger language plpgsql as $$
        declare expected text;
        begin
          select run into expected from load_guard;
          if expected is not null and
            ((tg_op <> 'INSERT' and old.simulation_run_id is distinct from expected) or
             (tg_op <> 'DELETE' and new.simulation_run_id is distinct from expected)) then
            raise exception 'cross-run write to %, expected %', tg_table_name, expected;
          end if;
          return null;
        end $$;
        """);
    for (String table :
        List.of(
            "accounts",
            "transfers",
            "transfer_trace_events",
            "journal_entries",
            "journal_postings",
            "authorizations",
            "authorization_captures",
            "authorization_events")) {
      sql.execute(
          "create trigger guard_run after insert or update or delete on "
              + table
              + " for each row execute function check_load_run()");
    }
  }

  void start(String run) {
    sql.update("insert into load_guard values (?)", run);
    ledger.postOpeningBalances(
        run,
        "independent-accounts",
        Instant.EPOCH,
        PaymentLoad.SEED,
        List.of(
            new OpeningBalanceAllocation(C, Money.of("1000", "USD")),
            new OpeningBalanceAllocation(D, Money.of("250", "USD"))));
    checkBalances(run, 0, 0, false);
  }

  Map<String, Object> backlog(String run) {
    return sql.queryForMap(
        """
        select count(*) as unresolved,
          coalesce(extract(epoch from now()-min(created_at))*1000,0) as oldest_ms
        from transfers where simulation_run_id=? and state in ('UNKNOWN','IN_PROGRESS')
        """,
        run);
  }

  void finish(String run, Work work, List<Sample> samples) {
    int n = samples.size();
    int controls = work.mixed() ? n / 2 : 0;
    int captures = work.capture() ? n - controls : 0;
    boolean recovery = work == Work.RECOVERY;
    assertThat(sql.queryForObject("select active_run_id from simulation_state", String.class))
        .isEqualTo(run);
    assertThat(
            sql.queryForList(
                "select id from transfers where simulation_run_id=?", String.class, run))
        .containsExactlyInAnyOrderElementsOf(samples.stream().map(Sample::id).distinct().toList())
        .hasSize(n);
    count(
        run,
        "transfers where simulation_run_id=? and state='COMPLETED' and amount=0.01 and"
            + " currency='USD'",
        n);
    count(run, "authorizations where simulation_run_id=?", captures);
    count(run, "authorization_captures where simulation_run_id=?", captures);
    count(run, "journal_entries where simulation_run_id=? and entry_type='OPENING'", 2);
    count(
        run,
        "authorizations where simulation_run_id=? and state='CAPTURED' and captured_amount=0.01 and"
            + " voided_amount=0",
        captures);
    count(
        run, "authorization_captures where simulation_run_id=? and outcome='COMPLETED'", captures);
    count(
        run,
        "transfer_trace_events where simulation_run_id=? and kind='FAULT_INJECTED'",
        work == Work.HEALTHY || work == Work.CAPTURE ? 0 : n - controls);
    count(
        run,
        "journal_entries where simulation_run_id=? and entry_type<>'OPENING'",
        recovery ? 2 * n : n);
    count(run, "journal_entries where simulation_run_id=? and entry_type='HOLD_CAPTURE'", captures);
    count(
        run,
        """
        (select e.id,p.currency from journal_entries e
         left join journal_postings p on p.journal_entry_id=e.id
         where e.simulation_run_id=? group by e.id,p.currency
         having count(p.id)=0 or p.currency<>'USD'
          or sum(case when p.direction='DEBIT' then p.amount else -p.amount end)<>0) bad
        """,
        0);
    count(
        run,
        """
(select t.id from transfers t
 join journal_entries e on e.simulation_run_id=t.simulation_run_id
   and e.transaction_id=t.id
 join journal_postings p on p.journal_entry_id=e.id
 join accounts a on a.id=p.account_id
 where t.simulation_run_id=? group by t.id
 having count(*) filter (where p.direction='DEBIT' and p.amount=t.amount
   and a.account_reference=t.from_account and a.institution_id=t.from_institution)=1
 and count(*) filter (where p.direction='CREDIT' and p.amount=t.amount
   and a.account_reference=t.to_account and a.institution_id=t.to_institution)=1
 and count(distinct e.id)=%d and count(*)=%d) settled
"""
            .formatted(recovery ? 2 : 1, recovery ? 4 : 2),
        n);
    checkBalances(run, n - controls, controls, recovery);
    assertThat(ledger.auditRunBalances(run).balancedAcrossAllAccounts()).isTrue();
    sql.update("delete from load_guard");
  }

  private void count(String run, String query, int expected) {
    assertThat(sql.queryForObject("select count(*) from " + query, Integer.class, run))
        .as(query)
        .isEqualTo(expected);
  }

  private void checkBalances(String run, int payments, int controls, boolean clearing) {
    Map<AccountRef, Integer> cents =
        new HashMap<>(
            Map.of(
                A,
                100000 - payments,
                B,
                25000 + payments,
                C,
                100000 - controls,
                D,
                25000 + controls,
                LedgerService.FIXTURE_EQUITY,
                -250000));
    if (clearing) cents.put(LedgerService.TRANSFER_CLEARING, 0);
    for (var account : ledger.listAccountBalances(run)) {
      assertThat(account.currency()).isEqualTo("USD");
      assertThat(account.reservedBalance()).isZero();
      assertThat(cents).containsKey(account.account());
      assertThat(account.settledBalance())
          .as(account.account().toString())
          .isEqualByComparingTo(BigDecimal.valueOf(cents.remove(account.account()), 2));
    }
    assertThat(cents).isEmpty();
  }
}
