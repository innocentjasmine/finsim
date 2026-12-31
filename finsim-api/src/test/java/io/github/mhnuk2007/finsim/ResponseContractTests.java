package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshotParticipant;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmCallOutcome;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.AtmDispenseResponsePayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.LegRequestPayload;
import io.github.mhnuk2007.finsim.transfer.internal.ParticipantClient.PaymentCallOutcome;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Validates bodies that the running servlet stack serializes against the schema the contract gives
 * for their operation and status, and keeps the ones the Cockpit reads in {@code
 * contract/fixtures/api-responses.json}, which its tests compile against its own types.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ResponseContractTests {

  private static final Path CONTRACT_DIR = Path.of("..", "contract").toAbsolutePath().normalize();
  private static final Path FIXTURE = CONTRACT_DIR.resolve("fixtures/api-responses.json");
  private static final JsonMapper JSON = JsonMapper.shared();
  private static final JsonNode CONTRACT =
      new YAMLMapper().readTree(CONTRACT_DIR.resolve("finsim-v1.openapi.yaml").toFile());
  private static final SchemaRegistry SCHEMAS =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private static final Pattern GENERATED_ID =
      Pattern.compile("\\b(?:(tx|run|snap)-)?[0-9a-f]{8}(?:-?[0-9a-f]){4,28}\\b");
  private static final Pattern INSTANT = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z");
  private static final Pattern DURATION = Pattern.compile("\"durationMs\":\\d+");

  private static final String TRANSFERS = "/api/v1/networks/sandbox/transfers";
  private static final String TRANSFER =
      """
      {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},
       "to":{"institutionId":"bank-b","accountReference":"ACC-2"},
       "money":{"amount":"%s","currency":"USD"},"reference":"contract"}\
      """;

  @Value("${local.server.port}")
  int port;

  @Autowired SimulationLifecycleService lifecycleService;
  @MockitoBean ParticipantClient participantClient;
  @MockitoSpyBean VirtualClockSnapshotParticipant clockParticipant;

  private final HttpClient http = HttpClient.newHttpClient();
  private final ArrayNode captured = JSON.createArrayNode();
  private final Map<String, String> ids = new HashMap<>();
  private PaymentCallOutcome debit = PaymentCallOutcome.completed("debit-1");
  private PaymentCallOutcome credit = PaymentCallOutcome.completed("credit-1");

  @BeforeEach
  void startFromTheBaseline() {
    lifecycleService.resetToBaseline();
    when(participantClient.applyLeg(any(), any(), any()))
        .thenAnswer(
            call ->
                "DEBIT".equals(call.getArgument(2, LegRequestPayload.class).direction())
                    ? debit
                    : credit);
  }

  @Test
  @DisplayName("Issues #361, #362: transfers, ATM withdrawals and their errors match the contract")
  void platformReadsMatchTheContract() throws Exception {
    capture("createTransfer", 201, post(TRANSFERS, "contract-completed", TRANSFER.formatted("10")));
    check("createTransfer", 200, post(TRANSFERS, "contract-completed", TRANSFER.formatted("10")));
    capture("createTransfer", 409, post(TRANSFERS, "contract-completed", TRANSFER.formatted("11")));
    capture("createTransfer", 400, post(TRANSFERS, null, TRANSFER.formatted("10")));
    check(
        "createTransfer",
        404,
        post("/api/v1/networks/missing/transfers", "contract-404", TRANSFER.formatted("10")));

    debit = PaymentCallOutcome.rejected("AM04", "Insufficient funds");
    capture("createTransfer", 201, post(TRANSFERS, "contract-rejected", TRANSFER.formatted("10")));
    debit = PaymentCallOutcome.completed("debit-2");
    credit = PaymentCallOutcome.timedOut("Read timed out");
    capture("createTransfer", 201, post(TRANSFERS, "contract-unknown", TRANSFER.formatted("10")));

    String withdrawal = pendingAtmCompensation();
    JsonNode pending =
        capture("getTransfer", 200, get("/api/v1/transfers/" + withdrawal)).get("pendingAction");
    assertThat(pending.asString()).isEqualTo("COMPENSATE_UNFULFILLED");
    capture("getTrace", 200, get("/api/v1/transfers/" + withdrawal + "/trace"));
    check("getAtmWithdrawal", 200, get("/api/v1/atm/withdrawals/" + withdrawal));
    capture("getNetworkDirectory", 200, get("/api/v1/networks/sandbox/directory"));
    capture("getTransfer", 404, get("/api/v1/transfers/missing"));

    capture("listTransfers", 200, get("/api/v1/transfers?limit=2"));
    check("listTransfers", 400, get("/api/v1/transfers?limit=101"));

    capture(
        "addFault",
        201,
        post(
            "/api/v1/faults",
            null,
            "{\"target\":\"atm-01\",\"type\":\"TIMEOUT\",\"stage\":\"QUERY_DISPENSE\"}"));
    capture("listFaults", 200, get("/api/v1/faults"));

    assertMatchesFixture();
  }

  @Test
  @DisplayName("Issue #361: reset, restore and clock responses match the contract, failed or not")
  void simulationResponsesMatchTheContract() throws Exception {
    String advance = "/api/v1/clock/advance";
    check("getVirtualClock", 200, get("/api/v1/clock"));
    check("advanceVirtualClock", 200, post(advance, null, "{\"advanceBy\":\"PT1H\"}"));
    check("advanceVirtualClock", 400, post(advance, null, "{}"));

    JsonNode snapshot =
        check(
            "captureSimulationSnapshot",
            201,
            post("/api/v1/simulations/snapshots", null, "{\"name\":\"contract\"}"));
    String snapshots = "/api/v1/simulations/snapshots/";
    String restore = snapshots + snapshot.get("snapshotId").asString() + "/restore";
    check("restoreSimulationSnapshot", 200, post(restore, null, ""));
    check("restoreSimulationSnapshot", 404, post(snapshots + "missing/restore", null, ""));

    String run = lifecycleService.status().activeRunId();
    doThrow(new IllegalStateException("before the commit"))
        .when(clockParticipant)
        .prepareRestore(any());
    JsonNode rolledBack = check("restoreSimulationSnapshot", 500, post(restore, null, ""));
    assertThat(rolledBack.get("code").asString()).isEqualTo("INTERNAL_ERROR");
    assertThat(rolledBack.get("message").asString()).doesNotContain("before the commit");
    assertThat(lifecycleService.status().activeRunId()).isEqualTo(run);

    doCallRealMethod().when(clockParticipant).prepareRestore(any());
    doThrow(new IllegalStateException("after the commit")).when(clockParticipant).commit(any());
    JsonNode failed = check("restoreSimulationSnapshot", 500, post(restore, null, ""));
    assertThat(failed.get("code").asString()).isEqualTo("SIMULATION_RESTORE_FAILED");

    doCallRealMethod().when(clockParticipant).commit(any());
    JsonNode reset = check("resetSimulation", 200, post("/api/v1/simulations/reset", null, ""));
    assertThat(reset.get("snapshotId").isNull()).isTrue();
    check("getSimulationStatus", 200, get("/api/v1/simulations/status"));
  }

  @Test
  @DisplayName("Issue #362: a clock command has exactly one of advanceBy and advanceTo")
  void clockCommandsAreExclusive() {
    JsonNode command = CONTRACT.at("/components/schemas/AdvanceClockRequest");
    String by = "\"advanceBy\":\"PT1H\"";
    String to = "\"advanceTo\":\"2026-01-02T00:00:00Z\"";

    assertThat(violations(command, JSON.readTree("{" + by + "}"))).isEmpty();
    assertThat(violations(command, JSON.readTree("{" + to + "}"))).isEmpty();
    assertThat(violations(command, JSON.readTree("{}"))).isNotEmpty();
    assertThat(violations(command, JSON.readTree("{" + by + "," + to + "}"))).isNotEmpty();
  }

  @Test
  @DisplayName("Issue #362: every example in the contract matches its own schema")
  void contractExamplesMatchTheirSchemas() {
    List<String> problems = new ArrayList<>();
    int examples = collectExampleProblems(CONTRACT, "", problems);
    assertThat(examples).isPositive();
    assertThat(problems).isEmpty();
  }

  private static int collectExampleProblems(JsonNode node, String path, List<String> problems) {
    int examples = 0;
    if (node.path("examples").isArray()) {
      for (JsonNode example : node.get("examples")) {
        examples++;
        violations(node, example).forEach(error -> problems.add(path + ": " + error));
      }
    }
    if (node.has("schema") && node.has("example")) {
      examples++;
      violations(node.get("schema"), node.get("example"))
          .forEach(error -> problems.add(path + ": " + error));
    }
    for (Map.Entry<String, JsonNode> child : node.properties()) {
      examples += collectExampleProblems(child.getValue(), path + "/" + child.getKey(), problems);
    }
    for (int i = 0; node.isArray() && i < node.size(); i++) {
      examples += collectExampleProblems(node.get(i), path + "/" + i, problems);
    }
    return examples;
  }

  /** A withdrawal whose cash came out in part and whose compensating credit got no answer. */
  private String pendingAtmCompensation() throws Exception {
    assertThat(
            post(
                    "/api/v1/institutions",
                    null,
                    """
                    {"id":"atm-01","name":"Sample ATM","type":"ATM","baseUrl":"http://localhost:9005",
                     "capabilities":["CASH_DISPENSE","STATUS_QUERY"]}\
                    """)
                .statusCode())
        .isIn(200, 201);
    assertThat(
            post("/api/v1/networks/sandbox/members", null, "{\"institutionId\":\"atm-01\"}")
                .statusCode())
        .isIn(200, 201);
    when(participantClient.dispenseCash(any(), any(), any()))
        .thenAnswer(
            call ->
                AtmCallOutcome.completed(
                    new AtmDispenseResponsePayload(
                        "DISPENSE_STATUS_CONFIRMED",
                        "atm-01",
                        call.getArgument(2, AtmDispenseRequestPayload.class).transactionId(),
                        "USD",
                        "200.00",
                        "80.00",
                        "120.00",
                        "PARTIALLY_DISPENSED",
                        "ATM_HARDWARE_FAULT",
                        "SYNTHETIC")));
    JsonNode withdrawal =
        check(
            "createAtmWithdrawal",
            201,
            post(
                "/api/v1/networks/sandbox/atm/withdrawals",
                "contract-withdrawal",
                """
                {"from":{"institutionId":"bank-a","accountReference":"ACC-1"},"terminalId":"atm-01",
                 "money":{"amount":"200.00","currency":"USD"},"reference":"contract"}\
                """));
    return withdrawal.get("transactionId").asString();
  }

  private JsonNode capture(String operation, int status, HttpResponse<String> response) {
    check(operation, status, response);
    String body = INSTANT.matcher(response.body()).replaceAll("2026-01-01T00:00:00Z");
    body = DURATION.matcher(body).replaceAll("\"durationMs\":0");
    body = GENERATED_ID.matcher(body).replaceAll(id -> stableId(id.group(), id.group(1)));
    ObjectNode entry = captured.addObject().put("operation", operation).put("status", status);
    entry.set("body", JSON.readTree(body));
    return entry.get("body");
  }

  private String stableId(String id, String prefix) {
    return ids.computeIfAbsent(
        id, unseen -> (prefix == null ? "id" : prefix) + "-" + (ids.size() + 1));
  }

  private static JsonNode check(String operation, int status, HttpResponse<String> response) {
    assertThat(response.statusCode()).as("%s: %s", operation, response.body()).isEqualTo(status);
    JsonNode body = JSON.readTree(response.body());
    assertThat(violations(responseSchema(operation, status), body))
        .as("%s %d %s", operation, status, body)
        .isEmpty();
    return body;
  }

  private static JsonNode responseSchema(String operation, int status) {
    for (JsonNode path : CONTRACT.get("paths")) {
      for (JsonNode method : path) {
        if (operation.equals(method.path("operationId").asString(""))) {
          JsonNode response = method.at("/responses/" + status);
          if (response.has("$ref")) {
            response = CONTRACT.at(response.get("$ref").asString().substring(1));
          }
          JsonNode schema = response.at("/content/application~1json/schema");
          assertThat(schema.isObject()).as("%s documents %d", operation, status).isTrue();
          return schema;
        }
      }
    }
    throw new AssertionError("The contract has no operation " + operation);
  }

  private static List<Error> violations(JsonNode schema, JsonNode instance) {
    ObjectNode document = JSON.createObjectNode();
    document.set("components", CONTRACT.get("components"));
    document.putArray("allOf").add(schema);
    return SCHEMAS
        .getSchema(document)
        .validate(
            instance.toString(),
            InputFormat.JSON,
            context -> context.executionConfig(config -> config.formatAssertionsEnabled(true)));
  }

  private void assertMatchesFixture() throws Exception {
    JsonNode expected = Files.exists(FIXTURE) ? JSON.readTree(FIXTURE.toFile()) : null;
    if (!captured.equals(expected)) {
      Path actual = Path.of("build", "api-responses.json").toAbsolutePath();
      Files.writeString(actual, captured.toPrettyString() + "\n");
      throw new AssertionError(
          "The responses changed. If that is meant, copy %s over %s:%n%s"
              .formatted(actual, FIXTURE, captured.toPrettyString()));
    }
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(request(path).GET().build(), BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String key, String body) throws Exception {
    HttpRequest.Builder request =
        request(path)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body));
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return http.send(request.build(), BodyHandlers.ofString());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
  }
}
