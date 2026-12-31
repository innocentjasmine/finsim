package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Verifies populated PostgreSQL upgrades from V8 and V12 through the latest Flyway migration
 * without rewriting applied migrations (Issue #379). Uses separate databases per upgrade path so
 * migrations querying {@code pg_constraint} run in full isolation.
 */
@Testcontainers
class PopulatedMigrationUpgradeTests {

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_upgrade")
          .withUsername("finsim")
          .withPassword("finsim");

  private String jdbcUrlFor(String dbName) {
    return postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + dbName);
  }

  private void createDatabase(String dbName) throws SQLException {
    try (Connection conn =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {
      st.execute("CREATE DATABASE " + dbName);
    }
  }

  private Flyway flywayForDatabase(String dbName, String target) {
    var config =
        Flyway.configure()
            .dataSource(jdbcUrlFor(dbName), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration");
    if (target != null) {
      config.target(target);
    }
    return config.load();
  }

  @Test
  @DisplayName(
      "Issue #379: upgrades populated V8 database through V17 preserving keys, archive, data, and registry continuity")
  void upgradesPopulatedV8DatabaseToLatest() throws Exception {
    String db = "finsim_upgrade_v8";
    createDatabase(db);
    flywayForDatabase(db, "8").migrate();

    try (Connection conn =
            DriverManager.getConnection(
                jdbcUrlFor(db), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {

      st.execute(
          """
          INSERT INTO institutions
            (id, name, type, base_url, status, capabilities, currencies, provenance)
          VALUES
            ('legacy-bank', 'Legacy Bank', 'BANK', 'http://legacy:9000', 'ACTIVE',
             'ACCOUNT_DEBIT,ACCOUNT_CREDIT', 'USD', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO registry_institutions
            (institution_id, name, institution_type, base_url, status, provenance)
          VALUES
            ('bank-a', 'Bank A', 'BANK', 'http://bank-a:9001', 'ACTIVE', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO registry_institution_capabilities (institution_id, capability)
          VALUES ('bank-a', 'ACCOUNT_DEBIT')
          """);
      st.execute(
          """
          INSERT INTO transfers
            (id, network_id, idempotency_key, state, current_stage,
             from_institution, from_account, to_institution, to_account,
             amount, currency, reference, provenance)
          VALUES
            ('tx-v8-001', 'sandbox', 'idem-v8-001', 'COMPLETED', 'credit_destination',
             'bank-a', 'ACC-1', 'atm-01', 'TERM-1',
             123.45678901, 'USD', 'REF-V8', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO transfer_trace_events (transfer_id, kind, stage)
          VALUES ('tx-v8-001', 'STAGE', 'created')
          """);
      st.execute(
          """
          INSERT INTO atm_withdrawals
            (transfer_id, terminal_id, requested_amount, dispensed_amount, unfulfilled_amount,
             currency, hardware_state, adjustment_transaction_id, adjustment_idempotency_key, provenance)
          VALUES
            ('tx-v8-001', 'atm-01', 123.45678901, 123.45678901, 0.00000000,
             'USD', 'DISPENSED', 'tx-v8-001-adj', 'finsim:adjustment:tx-v8-001:reversal', 'SYNTHETIC')
          """);

      assertThat(queryLong(st, "SELECT COUNT(*) FROM institutions")).isEqualTo(1L);
      // Documented pre-V13 archive procedure (fails safely if archive table already exists).
      st.execute(
          """
          CREATE TABLE institutions_legacy_archive AS
          SELECT *, CURRENT_TIMESTAMP AS archived_at
          FROM institutions
          """);
      assertThat(queryString(st, "SELECT id FROM institutions_legacy_archive"))
          .isEqualTo("legacy-bank");
    }

    Flyway upgraded = flywayForDatabase(db, null);
    upgraded.migrate();
    assertThatCode(upgraded::validate).doesNotThrowAnyException();

    try (Connection conn =
            DriverManager.getConnection(
                jdbcUrlFor(db), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {

      assertThat(queryString(st, "SELECT id FROM transfers WHERE idempotency_key = 'idem-v8-001'"))
          .isEqualTo("tx-v8-001");
      assertThat(queryString(st, "SELECT simulation_run_id FROM transfers WHERE id = 'tx-v8-001'"))
          .isEqualTo("default-run");
      assertThat(queryDecimal(st, "SELECT amount FROM transfers WHERE id = 'tx-v8-001'"))
          .isEqualByComparingTo(new BigDecimal("123.45678901"));
      assertThat(
              queryString(
                  st,
                  "SELECT simulation_run_id FROM transfer_trace_events WHERE transfer_id = 'tx-v8-001'"))
          .isEqualTo("default-run");
      assertThat(
              queryString(
                  st,
                  "SELECT simulation_run_id FROM atm_withdrawals WHERE transfer_id = 'tx-v8-001'"))
          .isEqualTo("default-run");

      // V9 uniqueness rejects duplicate in default-run with SQLSTATE 23505 on
      // uk_transfers_run_idempotency
      assertThatThrownBy(
              () ->
                  st.execute(
                      """
                      INSERT INTO transfers
                        (id, simulation_run_id, network_id, idempotency_key, state,
                         from_institution, from_account, to_institution, to_account,
                         amount, currency, provenance)
                      VALUES
                        ('tx-v8-dup', 'default-run', 'sandbox', 'idem-v8-001', 'CREATED',
                         'bank-a', 'ACC-1', 'bank-b', 'ACC-2', 1.00, 'USD', 'SYNTHETIC')
                      """))
          .isInstanceOf(SQLException.class)
          .satisfies(
              ex -> {
                SQLException sqlEx = (SQLException) ex;
                assertThat(sqlEx.getSQLState()).isEqualTo("23505");
                assertThat(sqlEx.getMessage()).contains("uk_transfers_run_idempotency");
              });
      assertThatCode(
              () ->
                  st.execute(
                      """
                      INSERT INTO transfers
                        (id, simulation_run_id, network_id, idempotency_key, state,
                         from_institution, from_account, to_institution, to_account,
                         amount, currency, provenance)
                      VALUES
                        ('tx-v8-run2', 'run-2', 'sandbox', 'idem-v8-001', 'CREATED',
                         'bank-a', 'ACC-1', 'bank-b', 'ACC-2', 1.00, 'USD', 'SYNTHETIC')
                      """))
          .doesNotThrowAnyException();

      assertThat(
              queryString(
                  st, "SELECT status FROM registry_institutions WHERE institution_id = 'bank-a'"))
          .isEqualTo("ACTIVE");
      assertThat(
              queryString(
                  st, "SELECT base_url FROM registry_institutions WHERE institution_id = 'bank-a'"))
          .isEqualTo("http://bank-a:9001");
      assertThat(
              queryString(
                  st,
                  "SELECT capability FROM registry_institution_capabilities WHERE institution_id = 'bank-a'"))
          .isEqualTo("ACCOUNT_DEBIT");
      // Archived legacy row survives V13 while legacy table itself is dropped.
      assertThat(queryString(st, "SELECT id FROM institutions_legacy_archive"))
          .isEqualTo("legacy-bank");
      assertThat(
              queryLong(
                  st,
                  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'institutions'"))
          .isZero();
    }
  }

  @Test
  @DisplayName(
      "Issue #379: upgrades populated V12 database through V17 preserving per-account reconciliation, archive, and sealing")
  void upgradesPopulatedV12DatabaseToLatest() throws Exception {
    String db = "finsim_upgrade_v12";
    createDatabase(db);
    flywayForDatabase(db, "12").migrate();

    BigDecimal preTotalDebits;
    BigDecimal preTotalCredits;
    long preEntryCount;
    long prePostingCount;

    try (Connection conn =
            DriverManager.getConnection(
                jdbcUrlFor(db), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {

      st.execute(
          """
          INSERT INTO institutions
            (id, name, type, base_url, status, capabilities, currencies, provenance)
          VALUES
            ('legacy-v12', 'Legacy V12 Bank', 'BANK', 'http://legacy:9000', 'ACTIVE',
             'ACCOUNT_DEBIT', 'USD', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO registry_institutions
            (institution_id, name, institution_type, base_url, status, provenance)
          VALUES
            ('bank-a', 'Bank A', 'BANK', 'http://bank-a:9001', 'ACTIVE', 'SYNTHETIC')
          """);

      conn.setAutoCommit(false);
      st.execute(
          """
          INSERT INTO accounts
            (id, simulation_run_id, institution_id, account_reference, currency, settled_balance, reserved_balance, provenance)
          VALUES
            ('acc-v12-a', 'run-v12', 'bank-a', 'A1', 'USD', -50.00000000, 0.00000000, 'SYNTHETIC'),
            ('acc-v12-b', 'run-v12', 'bank-b', 'B1', 'USD', 50.00000000, 0.00000000, 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO journal_entries
            (id, simulation_run_id, transaction_id, idempotency_key, entry_type, virtual_timestamp, description, provenance)
          VALUES
            ('je-v12-1', 'run-v12', 'tx-v12-1', 'idem-v12-1', 'STANDARD', '2026-12-20T00:00:00Z', 'V12 entry', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO journal_postings
            (id, simulation_run_id, journal_entry_id, account_id, direction, amount, currency, sequence_num, provenance)
          VALUES
            ('jp-v12-1', 'run-v12', 'je-v12-1', 'acc-v12-a', 'DEBIT', 50.00000000, 'USD', 1, 'SYNTHETIC'),
            ('jp-v12-2', 'run-v12', 'je-v12-1', 'acc-v12-b', 'CREDIT', 50.00000000, 'USD', 2, 'SYNTHETIC')
          """);
      conn.commit();
      conn.setAutoCommit(true);

      preEntryCount = queryLong(st, "SELECT COUNT(*) FROM journal_entries");
      prePostingCount = queryLong(st, "SELECT COUNT(*) FROM journal_postings");
      preTotalDebits =
          queryDecimal(st, "SELECT SUM(amount) FROM journal_postings WHERE direction = 'DEBIT'");
      preTotalCredits =
          queryDecimal(st, "SELECT SUM(amount) FROM journal_postings WHERE direction = 'CREDIT'");

      st.execute(
          """
          CREATE TABLE institutions_legacy_archive AS
          SELECT *, CURRENT_TIMESTAMP AS archived_at
          FROM institutions
          """);
      assertThat(queryString(st, "SELECT id FROM institutions_legacy_archive"))
          .isEqualTo("legacy-v12");
    }

    Flyway upgraded = flywayForDatabase(db, null);
    upgraded.migrate();
    assertThatCode(upgraded::validate).doesNotThrowAnyException();

    try (Connection conn =
            DriverManager.getConnection(
                jdbcUrlFor(db), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {

      assertThat(queryLong(st, "SELECT COUNT(*) FROM journal_entries")).isEqualTo(preEntryCount);
      assertThat(queryLong(st, "SELECT COUNT(*) FROM journal_postings")).isEqualTo(prePostingCount);
      assertThat(
              queryDecimal(
                  st, "SELECT SUM(amount) FROM journal_postings WHERE direction = 'DEBIT'"))
          .isEqualByComparingTo(preTotalDebits);
      assertThat(
              queryDecimal(
                  st, "SELECT SUM(amount) FROM journal_postings WHERE direction = 'CREDIT'"))
          .isEqualByComparingTo(preTotalCredits);

      // Exact per-account settled/reserved balances reconcile against journal postings.
      assertThat(queryDecimal(st, "SELECT settled_balance FROM accounts WHERE id = 'acc-v12-a'"))
          .isEqualByComparingTo("-50.00000000");
      assertThat(queryDecimal(st, "SELECT reserved_balance FROM accounts WHERE id = 'acc-v12-a'"))
          .isEqualByComparingTo("0.00000000");
      assertThat(queryDecimal(st, "SELECT settled_balance FROM accounts WHERE id = 'acc-v12-b'"))
          .isEqualByComparingTo("50.00000000");
      assertThat(queryDecimal(st, "SELECT reserved_balance FROM accounts WHERE id = 'acc-v12-b'"))
          .isEqualByComparingTo("0.00000000");
      assertThat(
              queryLong(
                  st,
                  """
                  SELECT COUNT(*) FROM accounts a
                  WHERE a.settled_balance <> COALESCE((
                    SELECT SUM(CASE WHEN jp.direction = 'CREDIT' THEN jp.amount ELSE -jp.amount END)
                    FROM journal_postings jp WHERE jp.account_id = a.id
                  ), 0)
                  """))
          .isZero();

      // V14 seals pre-upgrade committed journal_entries against later appends.
      assertThatThrownBy(
              () ->
                  st.execute(
                      """
                      INSERT INTO journal_postings
                        (id, simulation_run_id, journal_entry_id, account_id, direction, amount, currency, sequence_num, provenance)
                      VALUES
                        ('jp-v12-late-1', 'run-v12', 'je-v12-1', 'acc-v12-a', 'DEBIT', 5.00, 'USD', 3, 'SYNTHETIC'),
                        ('jp-v12-late-2', 'run-v12', 'je-v12-1', 'acc-v12-b', 'CREDIT', 5.00, 'USD', 4, 'SYNTHETIC')
                      """))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("finalized journal entry");

      assertThat(
              queryString(
                  st, "SELECT status FROM registry_institutions WHERE institution_id = 'bank-a'"))
          .isEqualTo("ACTIVE");
      assertThat(
              queryString(
                  st, "SELECT base_url FROM registry_institutions WHERE institution_id = 'bank-a'"))
          .isEqualTo("http://bank-a:9001");
      assertThat(queryString(st, "SELECT id FROM institutions_legacy_archive"))
          .isEqualTo("legacy-v12");
      assertThat(
              queryLong(
                  st,
                  "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = 'institutions'"))
          .isZero();
    }
  }

  private static long queryLong(Statement st, String sql) throws SQLException {
    try (ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getLong(1);
    }
  }

  private static String queryString(Statement st, String sql) throws SQLException {
    try (ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getString(1);
    }
  }

  private static BigDecimal queryDecimal(Statement st, String sql) throws SQLException {
    try (ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getBigDecimal(1);
    }
  }
}
