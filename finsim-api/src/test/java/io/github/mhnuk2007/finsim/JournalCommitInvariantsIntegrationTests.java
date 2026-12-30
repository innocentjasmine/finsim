package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class JournalCommitInvariantsIntegrationTests {

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_invariants")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private PlatformTransactionManager transactionManager;

  private TransactionTemplate tx() {
    return new TransactionTemplate(transactionManager);
  }

  private String insertAccount(String runId, String inst, String ref, String currency) {
    String id = "acc-" + UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO accounts (id, simulation_run_id, institution_id, account_reference, currency,"
            + " settled_balance, reserved_balance, provenance, version, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, 0.00000000, 0.00000000, 'SYNTHETIC', 0, now(), now())",
        id,
        runId,
        inst,
        ref,
        currency);
    return id;
  }

  private void insertHeader(String entryId, String runId) {
    jdbcTemplate.update(
        "INSERT INTO journal_entries (id, simulation_run_id, transaction_id, idempotency_key,"
            + " entry_type, virtual_timestamp, description, provenance)"
            + " VALUES (?, ?, ?, ?, 'STANDARD', ?, 'test', 'SYNTHETIC')",
        entryId,
        runId,
        "tx-" + entryId,
        "idem-" + entryId,
        java.sql.Timestamp.from(Instant.parse("2026-12-26T00:00:00Z")));
  }

  private void insertPosting(
      String entryId,
      String runId,
      String accountId,
      String dir,
      String amount,
      String cur,
      int seq) {
    jdbcTemplate.update(
        "INSERT INTO journal_postings (id, simulation_run_id, journal_entry_id, account_id,"
            + " direction, amount, currency, sequence_num, provenance)"
            + " VALUES (?, ?, ?, ?, ?, ?::numeric, ?, ?, 'SYNTHETIC')",
        "pst-" + UUID.randomUUID(),
        runId,
        entryId,
        accountId,
        dir,
        amount,
        cur,
        seq);
  }

  @Test
  void balanceMayBeSuppliedByTheLastStatementAndRemainsAppendOnly() {
    String run = "late-" + UUID.randomUUID();
    String id = "je-" + UUID.randomUUID();
    String debit = insertAccount(run, "bank-a", "A", "USD");
    String credit = insertAccount(run, "bank-b", "B", "USD");
    tx().executeWithoutResult(
            status -> {
              insertHeader(id, run);
              insertPosting(id, run, debit, "DEBIT", "12", "USD", 1);
              insertPosting(id, run, credit, "CREDIT", "11.99999999", "USD", 2);
              insertPosting(id, run, credit, "CREDIT", "0.00000001", "USD", 3);
            });
    assertThat(jdbcTemplate.update("delete from journal_postings where journal_entry_id=?", id))
        .isZero();
    assertThat(
            jdbcTemplate.update("update journal_entries set description='edited' where id=?", id))
        .isZero();
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from journal_postings where journal_entry_id=?",
                Integer.class,
                id))
        .isEqualTo(3);
  }

  @Test
  void oppositeCurrencyDeltasCannotCancelAtCommit() {
    String run = "net-" + UUID.randomUUID();
    String id = "je-" + UUID.randomUUID();
    String usd = insertAccount(run, "bank-a", "A", "USD");
    String eur = insertAccount(run, "bank-b", "B", "EUR");
    var submitted = new AtomicBoolean();
    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(id, run);
                          insertPosting(id, run, usd, "DEBIT", "12", "USD", 1);
                          insertPosting(id, run, eur, "CREDIT", "12", "EUR", 2);
                          submitted.set(true);
                        }))
        .hasStackTraceContaining("Unbalanced journal entry");
    assertThat(submitted).isTrue();
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from journal_entries where id=?", Integer.class, id))
        .isZero();
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from journal_postings where journal_entry_id=?",
                Integer.class,
                id))
        .isZero();
  }

  @Test
  @DisplayName("Issue #346: rejects empty journal_entries header at commit")
  void rejectsEmptyHeaderAtCommit() {
    String runId = "run-346-empty-" + UUID.randomUUID();
    String entryId = "je-" + UUID.randomUUID();

    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(entryId, runId);
                          jdbcTemplate.execute("SET CONSTRAINTS ALL IMMEDIATE");
                        }))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("at least 2 postings");
  }

  @Test
  @DisplayName("Issue #346: rejects balanced pair with crossed simulation_run_id")
  void rejectsCrossedRunId() {
    String runA = "run-346-a-" + UUID.randomUUID();
    String runB = "run-346-b-" + UUID.randomUUID();
    String accA = insertAccount(runA, "bank-a", "A1", "USD");
    String accB = insertAccount(runB, "bank-b", "B1", "USD");
    String entryId = "je-" + UUID.randomUUID();

    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(entryId, runA);
                          insertPosting(entryId, runA, accA, "DEBIT", "10.00000000", "USD", 1);
                          insertPosting(entryId, runA, accB, "CREDIT", "10.00000000", "USD", 2);
                          jdbcTemplate.execute("SET CONSTRAINTS ALL IMMEDIATE");
                        }))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("fk_postings_account_run_currency");
  }

  @Test
  @DisplayName("Issue #346: rejects balanced pair with mismatched account currency")
  void rejectsMismatchedCurrency() {
    String runId = "run-346-cur-" + UUID.randomUUID();
    String accUsd = insertAccount(runId, "bank-a", "A1", "USD");
    String accEur = insertAccount(runId, "bank-b", "B1", "EUR");
    String entryId = "je-" + UUID.randomUUID();

    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(entryId, runId);
                          insertPosting(entryId, runId, accUsd, "DEBIT", "10.00000000", "USD", 1);
                          insertPosting(entryId, runId, accEur, "CREDIT", "10.00000000", "USD", 2);
                          jdbcTemplate.execute("SET CONSTRAINTS ALL IMMEDIATE");
                        }))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("fk_postings_account_run_currency");
  }

  @Test
  @DisplayName("Issue #346: rejects posting whose run mismatches journal_entries header")
  void rejectsPostingRunMismatchingHeader() {
    String runA = "run-346-hdr-a-" + UUID.randomUUID();
    String runB = "run-346-hdr-b-" + UUID.randomUUID();
    String accB = insertAccount(runB, "bank-b", "B1", "USD");
    String entryId = "je-" + UUID.randomUUID();

    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(entryId, runA);
                          insertPosting(entryId, runB, accB, "DEBIT", "10.00000000", "USD", 1);
                        }))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("fk_postings_entry_run");
  }

  @Test
  @DisplayName("Issue #346: seals finalized entry against balanced appends in a later transaction")
  void rejectsPostCommitAppendToFinalizedEntry() {
    String runId = "run-346-seal-" + UUID.randomUUID();
    String accA = insertAccount(runId, "bank-a", "A1", "USD");
    String accB = insertAccount(runId, "bank-b", "B1", "USD");
    String entryId = "je-" + UUID.randomUUID();

    tx().executeWithoutResult(
            status -> {
              insertHeader(entryId, runId);
              insertPosting(entryId, runId, accA, "DEBIT", "10.00000000", "USD", 1);
              insertPosting(entryId, runId, accB, "CREDIT", "10.00000000", "USD", 2);
            });

    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertPosting(entryId, runId, accA, "DEBIT", "5.00000000", "USD", 3);
                          insertPosting(entryId, runId, accB, "CREDIT", "5.00000000", "USD", 4);
                          jdbcTemplate.execute("SET CONSTRAINTS ALL IMMEDIATE");
                        }))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("finalized journal entry");
  }

  @Test
  @DisplayName("Issue #346: preserves valid multi-currency balanced batch in a single transaction")
  void preservesValidMultiCurrencyBatch() {
    String runId = "run-346-mc-" + UUID.randomUUID();
    String usdA = insertAccount(runId, "bank-a", "A1", "USD");
    String usdB = insertAccount(runId, "bank-b", "B1", "USD");
    String eurA = insertAccount(runId, "bank-a", "A1", "EUR");
    String eurB = insertAccount(runId, "bank-b", "B1", "EUR");
    String entryId = "je-" + UUID.randomUUID();

    assertThatCode(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          insertHeader(entryId, runId);
                          insertPosting(entryId, runId, usdA, "DEBIT", "100.00000000", "USD", 1);
                          insertPosting(entryId, runId, usdB, "CREDIT", "100.00000000", "USD", 2);
                          insertPosting(entryId, runId, eurA, "DEBIT", "50.00000000", "EUR", 3);
                          insertPosting(entryId, runId, eurB, "CREDIT", "50.00000000", "EUR", 4);
                        }))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("Issue #346: enforces ATM cash conservation on atm_withdrawals")
  void enforcesAtmCashConservation() {
    String txId = "tx-346-atm-" + UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO transfers (id, network_id, idempotency_key, state, from_institution,"
            + " from_account, to_institution, to_account, amount, currency, provenance,"
            + " created_at, updated_at, version, simulation_run_id)"
            + " VALUES (?, 'sandbox', ?, 'COMPLETED', 'bank-a', 'A1', 'atm-01', 'TERM',"
            + " 200.00000000, 'USD', 'SYNTHETIC', now(), now(), 0, 'default-run')",
        txId,
        "idem-" + txId);

    // Bad total: 80 + 100 != 200
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "INSERT INTO atm_withdrawals (transfer_id, terminal_id, requested_amount,"
                        + " dispensed_amount, unfulfilled_amount, currency, hardware_state,"
                        + " adjustment_transaction_id, adjustment_idempotency_key, provenance)"
                        + " VALUES (?, 'atm-01', 200.00000000, 80.00000000, 100.00000000, 'USD',"
                        + " 'PARTIALLY_DISPENSED', ?, ?, 'SYNTHETIC')",
                    txId,
                    txId + "-adj",
                    "adj-key-" + txId))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("chk_atm_withdrawals_conservation");

    // Valid partial dispense: 80 + 120 = 200
    assertThatCode(
            () ->
                jdbcTemplate.update(
                    "INSERT INTO atm_withdrawals (transfer_id, terminal_id, requested_amount,"
                        + " dispensed_amount, unfulfilled_amount, currency, hardware_state,"
                        + " adjustment_transaction_id, adjustment_idempotency_key, provenance)"
                        + " VALUES (?, 'atm-01', 200.00000000, 80.00000000, 120.00000000, 'USD',"
                        + " 'PARTIALLY_DISPENSED', ?, ?, 'SYNTHETIC')",
                    txId,
                    txId + "-adj",
                    "adj-key-" + txId))
        .doesNotThrowAnyException();
  }
}
