package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.CreateNetwork;
import io.github.mhnuk2007.finsim.registry.Institution;
import io.github.mhnuk2007.finsim.registry.InstitutionType;
import io.github.mhnuk2007.finsim.registry.RegisterInstitution;
import io.github.mhnuk2007.finsim.registry.Registry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Verifies V18 optional ACCOUNT_INQUIRY capability migration on both clean installs and populated
 * V17 -> V18 upgrades (Issue #171 Phase 2 / ADR 0009).
 */
@SpringBootTest
@Testcontainers
class AccountInquiryMigrationIntegrationTests {

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_inq_mig")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private Registry registry;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName(
      "Issue #171 Phase 2: clean install accepts explicit ACCOUNT_INQUIRY registration and rejects unknown capabilities")
  void cleanInstallRoundTripsAccountInquiryAndRejectsUnknown() {
    String id = "inq-" + UUID.randomUUID().toString().substring(0, 8);
    String net = "net-" + UUID.randomUUID().toString().substring(0, 8);
    Set<Capability> caps =
        Set.of(
            Capability.ACCOUNT_DEBIT,
            Capability.ACCOUNT_CREDIT,
            Capability.STATUS_QUERY,
            Capability.ACCOUNT_INQUIRY);

    Institution registered =
        registry
            .register(
                new RegisterInstitution(
                    id, "Inquiry Bank", InstitutionType.BANK, "http://localhost:19100", caps))
            .institution();
    assertThat(registered.capabilities()).containsExactlyInAnyOrderElementsOf(caps);

    Institution loaded = registry.institution(id);
    assertThat(loaded.capabilities()).containsExactlyInAnyOrderElementsOf(caps);

    registry.createNetwork(new CreateNetwork(net, "Inquiry Net", Set.of("USD")));
    registry.addMember(net, id);
    assertThat(registry.requireRoutable(net, id, Capability.ACCOUNT_INQUIRY).id()).isEqualTo(id);

    // Unknown capability must still be rejected by the CHECK constraint (SQLSTATE 23514).
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "INSERT INTO registry_institution_capabilities (institution_id, capability) VALUES (?, 'NOT_A_CAP')",
                    id))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            ex -> {
              Throwable cause = ex;
              String sqlState = null;
              while (cause != null) {
                if (cause instanceof SQLException sqlEx) {
                  sqlState = sqlEx.getSQLState();
                  break;
                }
                cause = cause.getCause();
              }
              assertThat(sqlState).isEqualTo("23514");
            });
  }

  @Test
  @DisplayName(
      "Issue #171 Phase 2: populated V17 -> V18 upgrade preserves exact bank and ATM capabilities without auto opt-in")
  void populatedV17UpgradePreservesExistingRegistrations() throws Exception {
    String db = "finsim_v17_to_v18";
    String dbUrl = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + db);

    try (Connection conn =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {
      st.execute("CREATE DATABASE " + db);
    }

    Flyway.configure()
        .dataSource(dbUrl, postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .target("17")
        .load()
        .migrate();

    try (Connection conn =
            DriverManager.getConnection(dbUrl, postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {
      st.execute(
          """
          INSERT INTO registry_institutions
            (institution_id, name, institution_type, base_url, status, provenance)
          VALUES
            ('v17-bank', 'V17 Bank', 'BANK', 'http://bank:9001', 'ACTIVE', 'SYNTHETIC'),
            ('v17-atm', 'V17 ATM', 'ATM', 'http://atm:9005', 'ACTIVE', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO registry_institution_capabilities (institution_id, capability)
          VALUES
            ('v17-bank', 'ACCOUNT_DEBIT'),
            ('v17-bank', 'ACCOUNT_CREDIT'),
            ('v17-bank', 'STATUS_QUERY'),
            ('v17-atm', 'CASH_DISPENSE'),
            ('v17-atm', 'STATUS_QUERY')
          """);
    }

    Flyway upgraded =
        Flyway.configure()
            .dataSource(dbUrl, postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration")
            .load();
    upgraded.migrate();
    assertThatCode(upgraded::validate).doesNotThrowAnyException();

    try (Connection conn =
            DriverManager.getConnection(dbUrl, postgres.getUsername(), postgres.getPassword());
        Statement st = conn.createStatement()) {
      assertThat(capabilitiesFor(st, "v17-bank"))
          .containsExactlyInAnyOrder("ACCOUNT_DEBIT", "ACCOUNT_CREDIT", "STATUS_QUERY");
      assertThat(capabilitiesFor(st, "v17-atm"))
          .containsExactlyInAnyOrder("CASH_DISPENSE", "STATUS_QUERY");

      // Explicit opt-in after upgrade succeeds.
      st.execute(
          """
          INSERT INTO registry_institutions
            (institution_id, name, institution_type, base_url, status, provenance)
          VALUES
            ('v18-bank', 'V18 Inquiry Bank', 'BANK', 'http://bank-v18:9002', 'ACTIVE', 'SYNTHETIC')
          """);
      st.execute(
          """
          INSERT INTO registry_institution_capabilities (institution_id, capability)
          VALUES ('v18-bank', 'ACCOUNT_INQUIRY')
          """);
      assertThat(capabilitiesFor(st, "v18-bank")).containsExactly("ACCOUNT_INQUIRY");

      // Unknown capability fails CHECK constraint (SQLSTATE 23514).
      assertThatThrownBy(
              () ->
                  st.execute(
                      "INSERT INTO registry_institution_capabilities (institution_id, capability) VALUES ('v18-bank', 'BOGUS_CAP')"))
          .isInstanceOf(SQLException.class)
          .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
    }
  }

  private static Set<String> capabilitiesFor(Statement st, String institutionId)
      throws SQLException {
    Set<String> caps = new HashSet<>();
    try (ResultSet rs =
        st.executeQuery(
            "SELECT capability FROM registry_institution_capabilities WHERE institution_id = '"
                + institutionId
                + "'")) {
      while (rs.next()) {
        caps.add(rs.getString(1));
      }
    }
    return caps;
  }
}
