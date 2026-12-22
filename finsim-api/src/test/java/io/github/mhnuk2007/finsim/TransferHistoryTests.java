package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TransferHistoryTests.SqlCaptureConfiguration.class})
class TransferHistoryTests {
  @Autowired JdbcTemplate jdbc;
  @Autowired SimulationRunContext runContext;
  @Autowired SqlCapture sqlCapture;

  @Value("${local.server.port}")
  int port;

  private final HttpClient http = HttpClient.newHttpClient();

  private HttpResponse<String> list(String query) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/transfers" + query))
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, HttpRequest.BodyPublisher body) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(body)
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    SqlCapture sqlCapture() {
      return new SqlCapture();
    }

    @Bean
    HibernatePropertiesCustomizer captureStatements(SqlCapture capture) {
      return properties -> properties.put(AvailableSettings.STATEMENT_INSPECTOR, capture);
    }
  }

  static class SqlCapture implements StatementInspector {
    private final ConcurrentLinkedQueue<String> statements = new ConcurrentLinkedQueue<>();

    @Override
    public String inspect(String sql) {
      statements.add(sql);
      return sql;
    }
  }

  @Test
  void listsScopedAndFilteredPagesWithoutStages() throws Exception {
    String prefix = UUID.randomUUID().toString();
    String historical = "history-" + prefix;
    String active = SimulationRunContext.resolveRunId(runContext);
    for (int i = 0; i < 3; i++) {
      String id = prefix + "-" + i;
      jdbc.update(
          "INSERT INTO transfers (id, simulation_run_id, network_id, idempotency_key, state,"
              + " from_institution, from_account, to_institution, to_account, amount, currency,"
              + " provenance, created_at, updated_at) VALUES (?, ?, 'history-test', ?, 'COMPLETED',"
              + " 'bank-a', 'a', 'bank-b', 'b', 1, 'USD', 'SYNTHETIC',"
              + " '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')",
          id,
          i == 2 ? historical : active,
          id);
    }
    try {
      sqlCapture.statements.clear();
      var response =
          list("?networkId=history-test&state=COMPLETED&institutionId=bank-b&limit=2&offset=1");
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(sqlCapture.statements)
          .hasSize(2)
          .allSatisfy(
              sql ->
                  assertThat(sql)
                      .containsIgnoringCase("from transfers")
                      .doesNotContainIgnoringCase("transfer_stages"));
      assertThat(JsonPath.<Integer>read(response.body(), "$.total")).isEqualTo(2);
      assertThat(JsonPath.<Integer>read(response.body(), "$.limit")).isEqualTo(2);
      assertThat(JsonPath.<Integer>read(response.body(), "$.offset")).isEqualTo(1);
      assertThat(JsonPath.<String>read(response.body(), "$.items[0].transactionId"))
          .isEqualTo(prefix + "-0");
      assertThat(response.body())
          .doesNotContain("stageHistory")
          .contains("createdAt", "updatedAt", "networkId");
      assertThat(
              JsonPath.<List<?>>read(
                  list("?simulationRunId=%20" + historical + "%20").body(), "$.items"))
          .hasSize(1);
      assertThat(list("?limit=abc").statusCode()).isEqualTo(400);
      assertThat(list("?state=INVALID").statusCode()).isEqualTo(400);
      assertThat(list("?offset=-1").statusCode()).isEqualTo(400);
      assertThat(list("?simulationRunId=").statusCode()).isEqualTo(400);
      assertThat(list("?networkId=&state=&institutionId=").statusCode()).isEqualTo(200);
      var snapshot =
          post(
              "/api/v1/simulations/snapshots",
              HttpRequest.BodyPublishers.ofString("{\"name\":\"transfer-history\"}"));
      assertThat(snapshot.statusCode()).isEqualTo(201);
      String snapshotId = JsonPath.read(snapshot.body(), "$.snapshotId");

      var reset = post("/api/v1/simulations/reset", HttpRequest.BodyPublishers.noBody());
      assertThat(reset.statusCode()).isEqualTo(200);
      assertThat(JsonPath.<Integer>read(list("?networkId=history-test").body(), "$.total"))
          .isZero();
      assertThat(
              JsonPath.<Integer>read(
                  list("?networkId=history-test&simulationRunId=" + active).body(), "$.total"))
          .isEqualTo(2);

      String resetRun = JsonPath.read(reset.body(), "$.simulationRunId");
      jdbc.update(
          "UPDATE transfers SET simulation_run_id = ? WHERE id = ?", resetRun, prefix + "-2");
      assertThat(JsonPath.<Integer>read(list("?networkId=history-test").body(), "$.total"))
          .isEqualTo(1);
      var restore =
          post(
              "/api/v1/simulations/snapshots/" + snapshotId + "/restore",
              HttpRequest.BodyPublishers.noBody());
      assertThat(restore.statusCode()).isEqualTo(200);
      assertThat(JsonPath.<Integer>read(list("?networkId=history-test").body(), "$.total"))
          .isZero();
      assertThat(
              JsonPath.<Integer>read(
                  list("?networkId=history-test&simulationRunId=" + resetRun).body(), "$.total"))
          .isEqualTo(1);
    } finally {
      jdbc.update("DELETE FROM transfers WHERE id LIKE ?", prefix + "-%");
    }
  }
}
