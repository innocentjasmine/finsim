package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class DatabaseMigrationTests {

  @Autowired private DataSource dataSource;

  @Test
  void faultOrderMigrationBackfillsTimeThenIdAndAppendsNewRules() throws Exception {
    try (Connection connection = dataSource.getConnection();
        var statement = connection.createStatement()) {
      connection.setAutoCommit(false);
      try {
        statement.execute("CREATE SCHEMA fault_order_test");
        statement.execute("SET LOCAL search_path TO fault_order_test");
        statement.execute(
            "CREATE TABLE fault_rules (id varchar(64) PRIMARY KEY, created_at timestamptz NOT NULL)");
        statement.execute(
            """
            INSERT INTO fault_rules VALUES
              ('c', '2026-01-02'), ('z', '2026-01-01'), ('b', '2026-01-02')
            """);
        ScriptUtils.executeSqlScript(
            connection,
            new ClassPathResource("db/migration/V17__fault_rule_registration_order.sql"));
        statement.execute("INSERT INTO fault_rules (id, created_at) VALUES ('a', '2025-01-01')");
        try (ResultSet rows =
            statement.executeQuery("SELECT id FROM fault_rules ORDER BY registration_order, id")) {
          List<String> ids = new ArrayList<>();
          while (rows.next()) {
            ids.add(rows.getString(1));
          }
          assertThat(ids).containsExactly("z", "b", "c", "a");
        }
      } finally {
        connection.rollback();
      }
    }
  }

  @Test
  void transferHistoryIndexesIncludeRunAndStableOrdering() throws Exception {
    try (Connection connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement(
                "SELECT indexname, indexdef FROM pg_indexes WHERE tablename = 'transfers'"
                    + " AND indexname IN ('idx_transfers_run_history', 'idx_transfers_run_network_state_history')")) {
      List<String> definitions = new ArrayList<>();
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          definitions.add(rows.getString("indexdef"));
        }
      }
      assertThat(definitions).hasSize(2);
      assertThat(definitions)
          .anyMatch(
              definition -> definition.contains("(simulation_run_id, created_at DESC, id DESC)"));
      assertThat(definitions)
          .anyMatch(
              definition ->
                  definition.contains(
                      "(simulation_run_id, network_id, state, created_at DESC, id DESC)"));
    }
  }

  @Test
  @DisplayName("Flyway migrations run and create baseline tables with common columns")
  void flywayMigrationsCreateBaselineTables() throws Exception {
    try (Connection connection = dataSource.getConnection()) {
      DatabaseMetaData metaData = connection.getMetaData();

      List<String> tables = new ArrayList<>();
      try (ResultSet rs = metaData.getTables(null, null, "%", new String[] {"TABLE"})) {
        while (rs.next()) {
          tables.add(rs.getString("TABLE_NAME").toLowerCase());
        }
      }

      assertThat(tables)
          .contains(
              "registry_institutions",
              "transfers",
              "transfer_stages",
              "transfer_trace_events",
              "atm_withdrawals",
              "accounts",
              "journal_entries",
              "journal_postings",
              "fault_rules",
              "simulation_state",
              "simulation_snapshots",
              "flyway_schema_history")
          .doesNotContain("institutions");

      List<String> atmColumns = new ArrayList<>();
      try (ResultSet rs = metaData.getColumns(null, null, "atm_withdrawals", "%")) {
        while (rs.next()) {
          atmColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
      }
      assertThat(atmColumns)
          .as("Table atm_withdrawals must contain ADR 0002 columns")
          .contains(
              "transfer_id",
              "terminal_id",
              "requested_amount",
              "dispensed_amount",
              "unfulfilled_amount",
              "currency",
              "hardware_state",
              "reason_code",
              "adjustment_transaction_id",
              "adjustment_idempotency_key",
              "conflicting_event_detected",
              "provenance");

      // Verify common columns exist on primary entity tables: id, created_at, updated_at, version
      for (String table : List.of("transfers", "fault_rules")) {
        List<String> columns = new ArrayList<>();
        try (ResultSet rs = metaData.getColumns(null, null, table, "%")) {
          while (rs.next()) {
            columns.add(rs.getString("COLUMN_NAME").toLowerCase());
          }
        }
        assertThat(columns)
            .as("Table %s must contain common baseline columns", table)
            .contains("id", "created_at", "updated_at", "version");
        if ("fault_rules".equals(table)) {
          assertThat(columns).contains("stage", "behavior", "registration_order");
        }
      }

      List<String> traceColumns = new ArrayList<>();
      try (ResultSet rs = metaData.getColumns(null, null, "transfer_trace_events", "%")) {
        while (rs.next()) {
          traceColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
      }
      assertThat(traceColumns)
          .as("Table transfer_trace_events must contain expected columns including virtual_at")
          .contains("id", "transfer_id", "kind", "created_at", "virtual_at");

      List<String> stateColumns = new ArrayList<>();
      try (ResultSet rs = metaData.getColumns(null, null, "simulation_state", "%")) {
        while (rs.next()) {
          stateColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
      }
      assertThat(stateColumns)
          .as("Table simulation_state must contain V10 ADR 0005 columns")
          .contains("id", "active_run_id", "lifecycle_status", "boot_id", "updated_at");

      List<String> snapshotColumns = new ArrayList<>();
      try (ResultSet rs = metaData.getColumns(null, null, "simulation_snapshots", "%")) {
        while (rs.next()) {
          snapshotColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
      }
      assertThat(snapshotColumns)
          .as("Table simulation_snapshots must contain V10 ADR 0005 columns")
          .contains(
              "snapshot_id",
              "name",
              "description",
              "source_run_id",
              "boot_id",
              "virtual_timestamp",
              "payload_json",
              "checksum_sha256",
              "created_at");
    }
  }
}
