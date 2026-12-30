package io.github.mhnuk2007.finsim.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class FinSimCliTest {

  private HttpServer server;
  private final AtomicReference<String> lastMethod = new AtomicReference<>();
  private final AtomicReference<String> lastPath = new AtomicReference<>();
  private final AtomicReference<String> lastRawPath = new AtomicReference<>();
  private final AtomicReference<String> lastQuery = new AtomicReference<>();
  private final AtomicReference<String> lastBody = new AtomicReference<>();
  private final AtomicReference<String> lastIdempotencyKey = new AtomicReference<>();
  private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
  private final java.util.concurrent.atomic.AtomicInteger requestCount =
      new java.util.concurrent.atomic.AtomicInteger();

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  /** Starts a stub FinSim that answers every request with the given status and body. */
  private String stubFinSim(int status, String responseBody) throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requestCount.incrementAndGet();
          lastMethod.set(exchange.getRequestMethod());
          lastPath.set(exchange.getRequestURI().getPath());
          lastRawPath.set(exchange.getRequestURI().getRawPath());
          lastQuery.set(exchange.getRequestURI().getRawQuery());
          lastIdempotencyKey.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
          lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          lastBody.set(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    return "http://localhost:" + server.getAddress().getPort();
  }

  private record Result(int exit, String out, String err) {}

  private static Result run(String... args) {
    StringWriter out = new StringWriter();
    StringWriter err = new StringWriter();
    CommandLine cli = new CommandLine(new FinSimCli());
    cli.setOut(new PrintWriter(out));
    cli.setErr(new PrintWriter(err));
    int exit = cli.execute(args);
    return new Result(exit, out.toString(), err.toString());
  }

  @Test
  void helpExitsCleanly() {
    assertThat(run("--help").exit()).isZero();
  }

  @Test
  void everySubcommandAcceptsHelp() {
    for (String subcommand :
        List.of(
            "register",
            "institutions",
            "networks",
            "directory",
            "join",
            "verify",
            "transfer",
            "transfers",
            "trace",
            "resolve",
            "fault",
            "scenario")) {
      Result result = run(subcommand, "--help");
      assertThat(result.exit()).isZero();
      assertThat(result.out()).contains("finsim " + subcommand);
    }
  }

  @Test
  void shortHelpFlagWorksOnASubcommand() {
    Result result = run("register", "-h");
    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("finsim register");
  }

  private static final String TRANSFER_PAGE =
      """
      {"items":[
        {"transactionId":"tx-z","state":"UNKNOWN","networkId":"sandbox",
         "from":{"institutionId":"bank-a"},"to":{"institutionId":"bank-b"},
         "money":{"amount":"12345678901234.12340000","currency":"USD"}},
        {"transactionId":"tx-a","state":"COMPLETED","networkId":"sandbox",
         "from":{"institutionId":"bank-b"},"to":{"institutionId":"bank-a"},
         "money":{"amount":"0.01000000","currency":"EUR"}}],
       "total":52,"limit":25,"offset":0}
      """;

  @Test
  void transfersListsOnePageWithReadableExactAmountsAndServerOrder() throws Exception {
    String url = stubFinSim(200, TRANSFER_PAGE);
    Result result = run("transfers", "--finsim", url);
    assertThat(result.exit()).isZero();
    assertThat(result.err()).isEmpty();
    assertThat(lastMethod.get()).isEqualTo("GET");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers");
    assertThat(lastQuery.get()).isEqualTo("limit=25&offset=0");
    assertThat(requestCount.get()).isEqualTo(1);
    assertThat(result.out())
        .contains(
            "total 52",
            "limit 25",
            "offset 0",
            "UNKNOWN",
            "COMPLETED",
            "network=sandbox",
            "bank-a -> bank-b",
            "12345678901234.12340000 USD",
            "0.01000000 EUR");
    assertThat(result.out().indexOf("tx-z")).isLessThan(result.out().indexOf("tx-a"));
  }

  @Test
  void transfersEncodesCombinedFiltersAndHistoricalRunAndPreservesRawJson() throws Exception {
    String url = stubFinSim(200, TRANSFER_PAGE);
    Result result =
        run(
            "transfers",
            "--network",
            "net & one",
            "--institution",
            "bank/é",
            "--state",
            "UNKNOWN",
            "--simulation-run-id",
            "RUN-001+old",
            "--limit",
            "25",
            "--offset",
            "25",
            "--json",
            "--finsim",
            url);
    assertThat(result.exit()).isZero();
    assertThat(lastQuery.get())
        .isEqualTo(
            "networkId=net%20%26%20one&institutionId=bank%2F%C3%A9&state=UNKNOWN"
                + "&simulationRunId=RUN-001%2Bold&limit=25&offset=25");
    assertThat(requestCount.get()).isEqualTo(1);
    assertThat(result.out().strip()).isEqualTo(TRANSFER_PAGE.strip());
  }

  @Test
  void transfersAcceptsEmptyPagesInBothOutputModes() throws Exception {
    String page = "{\"items\":[],\"total\":0,\"limit\":100,\"offset\":0}";
    String url = stubFinSim(200, page);
    Result readable = run("transfers", "--limit", "100", "--finsim", url);
    assertThat(readable.exit()).isZero();
    assertThat(readable.out()).contains("No transfers found.", "total 0");
    Result json = run("transfers", "--json", "--finsim", url);
    assertThat(json.exit()).isZero();
    assertThat(json.out().strip()).isEqualTo(page);
  }

  @Test
  void transfersRejectsInvalidArgumentsBeforeSendingRequests() throws Exception {
    String url = stubFinSim(200, TRANSFER_PAGE);
    for (String[] options :
        List.of(
            new String[] {"--limit", "0"},
            new String[] {"--limit", "101"},
            new String[] {"--limit", "abc"},
            new String[] {"--offset", "-1"},
            new String[] {"--simulation-run-id", " "},
            new String[] {"--simulation-run-id", "x".repeat(65)})) {
      var args = new java.util.ArrayList<>(List.of("transfers", "--finsim", url));
      args.addAll(List.of(options));
      Result result = run(args.toArray(String[]::new));
      assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
      assertThat(result.err()).isNotEmpty();
    }
    assertThat(requestCount.get()).isZero();
  }

  @Test
  void transfersReportsHttpAndMalformedResponseFailures() throws Exception {
    String url = stubFinSim(400, "{\"code\":\"INVALID_REQUEST\"}");
    Result failure = run("transfers", "--state", "INVALID", "--json", "--finsim", url);
    assertThat(failure.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(failure.out()).isEmpty();
    assertThat(failure.err()).contains("HTTP 400", "INVALID_REQUEST");
  }

  @Test
  void transfersReportsMalformedReadableResponse() throws Exception {
    String url = stubFinSim(200, "{\"items\":null}");
    Result result = run("transfers", "--finsim", url);
    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(result.out()).isEmpty();
    assertThat(result.err()).contains("Invalid FinSim response");
  }

  @Test
  void verifyRequiresParticipantUrl() {
    assertThat(run("verify").exit()).isEqualTo(CommandLine.ExitCode.USAGE);
  }

  @Test
  void verifyValidatesUrlAndTimeoutBeforeSendingRequests() {
    assertThat(run("verify", "--url", "file:///tmp/bank").exit())
        .isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(run("verify", "--url", "http://localhost:1", "--timeout-ms", "0").exit())
        .isEqualTo(CommandLine.ExitCode.USAGE);
  }

  @Test
  void verifyJsonFailureIsMachineReadableAndReturnsOne() {
    Result result = run("verify", "--url", "http://localhost:1", "--json", "--timeout-ms", "100");
    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(ContractJson.parse(result.out().strip())).isInstanceOf(java.util.Map.class);
    assertThat(result.out()).doesNotContain("[FAIL]").doesNotContain("Warning:");
    assertThat(result.err()).contains("failed");
  }

  @Test
  void verifySummaryUsesActualPhaseCount() {
    var eightPhases =
        java.util.stream.IntStream.rangeClosed(1, 8)
            .mapToObj(i -> new ParticipantVerifier.Phase("Phase " + i, "PASS", List.of()))
            .toList();
    var eightResult =
        new ParticipantVerifier.Result("http://localhost:9001", true, 12L, eightPhases);
    assertThat(FinSimCli.Verify.verificationSummary(eightResult))
        .isEqualTo("All 8 conformance phases PASSED.");

    var threePhases = eightPhases.subList(0, 3);
    var threeResult =
        new ParticipantVerifier.Result("http://localhost:9001", true, 5L, threePhases);
    assertThat(FinSimCli.Verify.verificationSummary(threeResult))
        .isEqualTo("All 3 conformance phases PASSED.");

    var failedResult =
        new ParticipantVerifier.Result("http://localhost:9001", false, 8L, eightPhases);
    assertThat(FinSimCli.Verify.verificationSummary(failedResult))
        .isEqualTo("Participant verification FAILED.");
  }

  @Test
  void registerSendsTheInstitutionAndPrintsTheResponse() throws Exception {
    String url = stubFinSim(201, "{\"id\":\"my-bank\"}");

    Result result =
        run(
            "register",
            "--finsim",
            url,
            "--id",
            "my-bank",
            "--name",
            "My \"Bank\"",
            "--base-url",
            "http://localhost:9100",
            "--capabilities",
            "ACCOUNT_DEBIT,ACCOUNT_CREDIT,STATUS_QUERY");

    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("my-bank");
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/institutions");
    assertThat(lastBody.get())
        .contains("\"id\":\"my-bank\"")
        .contains("\"name\":\"My \\\"Bank\\\"\"")
        .contains("\"type\":\"BANK\"")
        .contains("\"capabilities\":[\"ACCOUNT_DEBIT\",\"ACCOUNT_CREDIT\",\"STATUS_QUERY\"]");
  }

  @Test
  void adminTokenFlagSendsBearerHeaderWithoutPrintingToken() throws Exception {
    String url = stubFinSim(201, "{\"id\":\"my-bank\"}");
    String token = "test-admin-token-1234567890";

    Result result =
        run(
            "register",
            "--finsim",
            url,
            "--admin-token",
            token,
            "--id",
            "my-bank",
            "--name",
            "My Bank",
            "--base-url",
            "http://localhost:9100",
            "--capabilities",
            "STATUS_QUERY");

    assertThat(result.exit()).isZero();
    assertThat(lastAuthorization.get()).isEqualTo("Bearer " + token);
    assertThat(result.out()).doesNotContain(token);
    assertThat(result.err()).doesNotContain(token);
    assertThat(run("register", "--help").out()).contains("--admin-token").doesNotContain(token);
  }

  @Test
  void adminTokenDefaultsFromEnvironmentVariable() throws Exception {
    var field = FinSimCli.Connection.class.getDeclaredField("adminToken");
    var option = field.getAnnotation(picocli.CommandLine.Option.class);

    assertThat(option.names()).containsExactly("--admin-token");
    assertThat(option.defaultValue()).isEqualTo("${env:FINSIM_ADMIN_TOKEN:-}");
    assertThat(option.description()).noneMatch(text -> text.contains("${DEFAULT-VALUE}"));
  }

  @Test
  void blankAdminTokenDoesNotSendAuthorizationHeader() throws Exception {
    String url = stubFinSim(200, "[]");

    Result result = run("institutions", "--finsim", url, "--admin-token", "   ");

    assertThat(result.exit()).isZero();
    assertThat(lastAuthorization.get()).isNull();
  }

  @Test
  void adminDisabledErrorIsReadableAndDoesNotPrintToken() throws Exception {
    String url = stubFinSim(403, "{\"code\":\"ADMIN_DISABLED\"}");
    String token = "test-admin-token-1234567890";

    Result result = run("fault", "clear", "--finsim", url, "--admin-token", token);

    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(lastAuthorization.get()).isEqualTo("Bearer " + token);
    assertThat(result.err()).contains("403").contains("ADMIN_DISABLED").doesNotContain(token);
    assertThat(result.out()).doesNotContain(token);
  }

  @Test
  void registerTrimsWhitespaceFromCapabilities() {
    String body =
        FinSimCli.Register.body(
            "my-bank",
            "My Bank",
            "BANK",
            "http://localhost:9100",
            List.of(" ACCOUNT_DEBIT ", "  ACCOUNT_CREDIT", "STATUS_QUERY  "));
    assertThat(body)
        .contains("\"capabilities\":[\"ACCOUNT_DEBIT\",\"ACCOUNT_CREDIT\",\"STATUS_QUERY\"]");
  }

  @Test
  void aFailureResponseGivesAReadableErrorAndANonZeroExit() throws Exception {
    String url = stubFinSim(409, "{\"code\":\"INSTITUTION_ALREADY_EXISTS\"}");

    Result result =
        run(
            "register",
            "--finsim",
            url,
            "--id",
            "my-bank",
            "--name",
            "x",
            "--base-url",
            "http://localhost:9100",
            "--capabilities",
            "STATUS_QUERY");

    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(result.err()).contains("409").contains("INSTITUTION_ALREADY_EXISTS");
  }

  @Test
  void listingInstitutionsAndNetworksUsesTheRightPaths() throws Exception {
    String url = stubFinSim(200, "[]");

    assertThat(run("institutions", "--finsim", url).exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/institutions");

    assertThat(run("institutions", "--finsim", url, "--id", "bank-a").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/institutions/bank-a");

    assertThat(run("networks", "--finsim", url).exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks");

    assertThat(run("networks", "--finsim", url, "--id", "sandbox").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox");

    assertThat(run("networks", "--finsim", url, "--id", "sandbox", "--directory").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/directory");

    assertThat(run("directory", "--finsim", url, "--network", "sandbox").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/directory");
  }

  @Test
  void registryLifecycleCommandsSendExpectedMethodsPathsAndPayloads() throws Exception {
    String url = stubFinSim(200, "{\"status\":\"SUSPENDED\"}");

    Result status =
        run("institutions", "status", "--id", "bank-a", "--status", "SUSPENDED", "--finsim", url);
    assertThat(status.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("PATCH");
    assertThat(lastPath.get()).isEqualTo("/api/v1/institutions/bank-a");
    assertThat(lastBody.get()).isEqualTo("{\"status\":\"SUSPENDED\"}");

    Result remove =
        run(
            "networks",
            "remove-member",
            "--network",
            "sandbox",
            "--institution",
            "bank-a",
            "--finsim",
            url);
    assertThat(remove.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("DELETE");
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/members/bank-a");
  }

  @Test
  void registryLifecycleCommandsReportApiFailures() throws Exception {
    String url = stubFinSim(404, "{\"code\":\"INSTITUTION_NOT_FOUND\"}");

    Result status =
        run("institutions", "status", "--id", "missing", "--status", "ACTIVE", "--finsim", url);
    assertThat(status.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(status.err()).contains("404").contains("INSTITUTION_NOT_FOUND");

    Result remove =
        run(
            "networks",
            "remove-member",
            "--network",
            "sandbox",
            "--institution",
            "missing",
            "--finsim",
            url);
    assertThat(remove.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(remove.err()).contains("404");
  }

  @Test
  void commandsEncodeSpecialCharactersInDynamicPathSegments() throws Exception {
    String url = stubFinSim(200, "{}");
    String id = "id #?%[]";
    String encoded = "id%20%23%3F%25%5B%5D";

    assertEncodedPath(
        "/api/v1/institutions/" + encoded, "institutions", "--id", id, "--finsim", url);
    assertEncodedPath("/api/v1/networks/" + encoded, "networks", "--id", id, "--finsim", url);
    assertEncodedPath(
        "/api/v1/networks/" + encoded + "/directory",
        "networks",
        "--id",
        id,
        "--directory",
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/networks/" + encoded + "/directory",
        "directory",
        "--network",
        id,
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/networks/" + encoded + "/members",
        "join",
        "--network",
        id,
        "--institution",
        "bank-a",
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/institutions/" + encoded,
        "institutions",
        "status",
        "--id",
        id,
        "--status",
        "SUSPENDED",
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/networks/" + encoded + "/members/" + encoded,
        "networks",
        "remove-member",
        "--network",
        id,
        "--institution",
        id,
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/networks/" + encoded + "/transfers",
        "transfer",
        "--network",
        id,
        "--from",
        "bank-a:ACC-1",
        "--to",
        "bank-b:ACC-2",
        "--amount",
        "1.00",
        "--finsim",
        url);
    assertEncodedPath(
        "/api/v1/transfers/" + encoded + "/trace", "trace", "--id", id, "--finsim", url);
    assertEncodedPath(
        "/api/v1/transfers/" + encoded + "/resolve", "resolve", "--id", id, "--finsim", url);
    assertEncodedPath("/api/v1/faults/" + encoded, "fault", "remove", "--id", id, "--finsim", url);
  }

  @Test
  void dotSegmentIdsAreRejectedBeforeMakingRequests() throws Exception {
    String url = stubFinSim(200, "{}");

    for (String id : List.of(".", "..")) {
      Result result = run("institutions", "--id", id, "--finsim", url);

      assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
      assertThat(result.err()).contains("Path segment must not be '.' or '..'.");
      assertThat(lastRawPath.get()).isNull();
    }
  }

  @Test
  void liveScenarioRejectsDotNetworkBeforeMakingRequests(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("dot-network.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "dot-network"
        network: "."
        seed: 1
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "10.00", currency: "USD" }]
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-a:ACC-1"
            amount: "1.00"
            currency: "USD"
        """);
    String url = stubFinSim(200, "{}");

    Result result = run("scenario", "run", scenario.toString(), "--live", "--finsim", url);

    assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(result.err()).contains("Path segment must not be '.' or '..'.");
    assertThat(lastRawPath.get()).isNull();
  }

  private void assertEncodedPath(String expectedPath, String... args) {
    Result result = run(args);

    assertThat(result.exit()).isZero();
    assertThat(lastRawPath.get()).isEqualTo(expectedPath);
    assertThat(lastQuery.get()).isNull();
  }

  @Test
  void networksDirectoryRequiresIdBeforeSendingRequests() throws Exception {
    String url = stubFinSim(200, "[]");

    Result result = run("networks", "--finsim", url, "--directory");

    assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(result.err()).contains("--directory requires a non-blank --id");
    assertThat(result.out()).isEmpty();
    assertThat(lastPath.get()).isNull();
  }

  @Test
  void networksDirectoryRejectsBlankIdBeforeSendingRequests() throws Exception {
    String url = stubFinSim(200, "[]");

    for (String id : List.of("", " ", "\t")) {
      Result result = run("networks", "--finsim", url, "--directory", "--id", id);

      assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
      assertThat(result.err()).contains("--directory requires a non-blank --id");
      assertThat(result.out()).isEmpty();
      assertThat(lastPath.get()).isNull();
    }
  }

  @Test
  void endpointPathsPreserveContextPathAndNormalizeSlashes() throws Exception {
    String url = stubFinSim(200, "[]");

    assertThat(run("institutions", "--finsim", url + "/prefix").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/prefix/api/v1/institutions");

    assertThat(run("institutions", "--finsim", url + "/prefix/").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/prefix/api/v1/institutions");

    assertThat(run("institutions", "--finsim", url + "/").exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/institutions");
  }

  @Test
  void baseUrlWithQueryOrFragmentIsRejectedBeforeSendingRequest() throws Exception {
    String url = stubFinSim(200, "[]");

    Result queryResult = run("institutions", "--finsim", url + "/?mode=test");
    assertThat(queryResult.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(queryResult.err()).contains("must not contain a query or fragment");
    assertThat(lastPath.get()).isNull();

    Result fragmentResult = run("institutions", "--finsim", url + "/#section");
    assertThat(fragmentResult.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(fragmentResult.err()).contains("must not contain a query or fragment");
    assertThat(lastPath.get()).isNull();
  }

  @Test
  void joinPostsTheMember() throws Exception {
    String url = stubFinSim(200, "{}");

    Result result = run("join", "--finsim", url, "--network", "sandbox", "--institution", "bank-a");

    assertThat(result.exit()).isZero();
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/members");
    assertThat(lastBody.get()).isEqualTo("{\"institutionId\":\"bank-a\"}");
  }

  @Test
  void anUnreachableFinSimIsAClearError() {
    Result result = run("institutions", "--finsim", "http://localhost:1");

    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(result.err()).contains("Cannot reach FinSim");
  }

  @Test
  void jsonFlagPrintsRawJsonWithoutExtraText() throws Exception {
    String body = "[{\"id\":\"bank-a\",\"name\":\"Bank A\"}]";
    String url = stubFinSim(200, body);

    Result result = run("institutions", "--json", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(result.out().strip()).isEqualTo(body);
    assertThat(result.err()).isEmpty();
  }

  @Test
  void shortJsonFlagBehavesLikeLongForm() throws Exception {
    String body = "[{\"id\":\"bank-a\"}]";
    String url = stubFinSim(200, body);

    Result result = run("institutions", "-j", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(result.out().strip()).isEqualTo(body);
    assertThat(result.err()).isEmpty();
  }

  @Test
  void defaultOutputIsUnchangedWithoutJsonFlag() throws Exception {
    String body = "[{\"id\":\"bank-a\"}]";
    String url = stubFinSim(200, body);

    Result result = run("institutions", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void jsonFlagKeepsErrorsOnStderr() throws Exception {
    String url = stubFinSim(409, "{\"code\":\"INSTITUTION_ALREADY_EXISTS\"}");

    Result result = run("institutions", "--json", "--finsim", url);

    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(result.out()).isEmpty();
    assertThat(result.err()).contains("409").contains("INSTITUTION_ALREADY_EXISTS");
  }

  @Test
  void jsonQuotingEscapesSpecialCharacters() {
    assertThat(Json.quote("a\"b\\c\nd")).isEqualTo("\"a\\\"b\\\\c\\nd\"");
    assertThat(Json.array(List.of("X", "Y"))).isEqualTo("[\"X\",\"Y\"]");
  }

  @Test
  void traceCommandDispatchesGetWithTransactionId() throws Exception {
    String body = "{\"transactionId\":\"tx-123\",\"events\":[]}";
    String url = stubFinSim(200, body);

    Result result = run("trace", "--id", "tx-123", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("GET");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers/tx-123/trace");
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void traceCommandAcceptsShortIdFlag() throws Exception {
    String body = "{\"transactionId\":\"tx-456\",\"events\":[]}";
    String url = stubFinSim(200, body);

    Result result = run("trace", "-t", "tx-456", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("GET");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers/tx-456/trace");
  }

  @Test
  void traceCommandAcceptsPositionalTransactionId() throws Exception {
    String body = "{\"transactionId\":\"tx-789\",\"events\":[]}";
    String url = stubFinSim(200, body);

    Result result = run("trace", "tx-789", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("GET");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers/tx-789/trace");
  }

  @Test
  void traceCommandRequiresTransactionId() {
    Result result = run("trace");

    assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(result.err()).contains("Transaction ID is required");
  }

  @Test
  void transferCommandDispatchesPostWithParsedParties() throws Exception {
    String body = "{\"transactionId\":\"tx-001\",\"state\":\"COMPLETED\"}";
    String url = stubFinSim(200, body);

    Result result =
        run(
            "transfer",
            "--finsim",
            url,
            "--network",
            "sandbox",
            "--from",
            "bank-a:ACC-1",
            "--to",
            "bank-b:ACC-2",
            "--amount",
            "100.00",
            "--currency",
            "USD",
            "--reference",
            "DEMO-001",
            "--idempotency-key",
            "custom-key-123");

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/transfers");
    assertThat(lastIdempotencyKey.get()).isEqualTo("custom-key-123");
    assertThat(lastBody.get())
        .contains("\"from\":{\"institutionId\":\"bank-a\",\"accountReference\":\"ACC-1\"}")
        .contains("\"to\":{\"institutionId\":\"bank-b\",\"accountReference\":\"ACC-2\"}")
        .contains("\"money\":{\"amount\":\"100.00\",\"currency\":\"USD\"}")
        .contains("\"reference\":\"DEMO-001\"");
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void transferCommandAllowsSeparateAccountFlags() throws Exception {
    String body = "{\"transactionId\":\"tx-002\",\"state\":\"COMPLETED\"}";
    String url = stubFinSim(200, body);

    Result result =
        run(
            "transfer",
            "--finsim",
            url,
            "--from",
            "bank-a",
            "--from-account",
            "ACC-1",
            "--to",
            "bank-b",
            "--to-account",
            "ACC-2",
            "--amount",
            "50.00");

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks/sandbox/transfers");
    assertThat(lastIdempotencyKey.get()).isNotBlank();
    assertThat(lastBody.get())
        .contains("\"from\":{\"institutionId\":\"bank-a\",\"accountReference\":\"ACC-1\"}")
        .contains("\"to\":{\"institutionId\":\"bank-b\",\"accountReference\":\"ACC-2\"}")
        .contains("\"money\":{\"amount\":\"50.00\",\"currency\":\"USD\"}")
        .contains("\"reference\":\"CLI-TRANSFER\"");
  }

  @Test
  void resolveCommandDispatchesPostWithTransactionId() throws Exception {
    String body = "{\"transactionId\":\"tx-rec-1\",\"state\":\"COMPLETED\"}";
    String url = stubFinSim(200, body);

    Result result = run("resolve", "--id", "tx-rec-1", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers/tx-rec-1/resolve");
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void resolveCommandAcceptsPositionalTransactionId() throws Exception {
    String body = "{\"transactionId\":\"tx-rec-2\",\"state\":\"REJECTED\"}";
    String url = stubFinSim(200, body);

    Result result = run("resolve", "tx-rec-2", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/transfers/tx-rec-2/resolve");
  }

  @Test
  void resolveCommandRequiresTransactionId() {
    Result result = run("resolve");

    assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(result.err()).contains("Transaction ID is required");
  }

  @Test
  void faultAddDispatchesPostWithAllConfiguredFields() throws Exception {
    String body = "{\"faultId\":\"f-1\",\"target\":\"bank-b\",\"type\":\"DELAY\"}";
    String url = stubFinSim(201, body);

    Result result =
        run(
            "fault",
            "add",
            "--finsim",
            url,
            "--target",
            "bank-b",
            "--type",
            "DELAY",
            "--delay",
            "500",
            "--probability",
            "0.8",
            "--times",
            "3",
            "--seed",
            "42");

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/faults");
    assertThat(lastBody.get())
        .contains("\"target\":\"bank-b\"")
        .contains("\"type\":\"DELAY\"")
        .contains("\"delayMs\":500")
        .contains("\"probability\":0.8")
        .contains("\"times\":3")
        .contains("\"seed\":42");
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void faultAddDispatchesStageAndBehaviorOptions() throws Exception {
    String body =
        "{\"faultId\":\"f-2\",\"target\":\"bank-b\",\"type\":\"TIMEOUT\",\"stage\":\"CREDIT\",\"behavior\":\"RESPONSE_LOST_AFTER_PROCESSING\"}";
    String url = stubFinSim(201, body);

    Result result =
        run(
            "fault",
            "add",
            "--finsim",
            url,
            "--target",
            "bank-b",
            "--type",
            "timeout",
            "--stage",
            "credit",
            "--behavior",
            "response_lost_after_processing",
            "--times",
            "1");

    assertThat(result.exit()).isZero();
    assertThat(lastBody.get())
        .contains("\"type\":\"TIMEOUT\"")
        .contains("\"stage\":\"CREDIT\"")
        .contains("\"behavior\":\"RESPONSE_LOST_AFTER_PROCESSING\"")
        .contains("\"times\":1");
  }

  @Test
  void faultListDispatchesGetToFaults() throws Exception {
    String body = "[{\"faultId\":\"f-1\"}]";
    String url = stubFinSim(200, body);

    Result result = run("fault", "list", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("GET");
    assertThat(lastPath.get()).isEqualTo("/api/v1/faults");
    assertThat(result.out().strip()).isEqualTo(body);
  }

  @Test
  void faultRemoveDispatchesDeleteById() throws Exception {
    String url = stubFinSim(204, "");

    Result result = run("fault", "remove", "--id", "f-123", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("DELETE");
    assertThat(lastPath.get()).isEqualTo("/api/v1/faults/f-123");
  }

  @Test
  void faultRemoveAcceptsPositionalId() throws Exception {
    String url = stubFinSim(204, "");

    Result result = run("fault", "remove", "f-456", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("DELETE");
    assertThat(lastPath.get()).isEqualTo("/api/v1/faults/f-456");
  }

  @Test
  void faultRemoveRequiresId() {
    Result result = run("fault", "remove");

    assertThat(result.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(result.err()).contains("Fault rule ID is required");
  }

  @Test
  void faultClearDispatchesDeleteToFaultsAndHelpWorks() throws Exception {
    String url = stubFinSim(204, "");

    Result result = run("fault", "clear", "--finsim", url);

    assertThat(result.exit()).isZero();
    assertThat(lastMethod.get()).isEqualTo("DELETE");
    assertThat(lastPath.get()).isEqualTo("/api/v1/faults");

    Result help = run("fault", "clear", "--help");
    assertThat(help.exit()).isZero();
    assertThat(help.out()).contains("finsim fault clear");
  }

  @Test
  void scenarioRunAndVerifyReplayPassesForValidYaml(@org.junit.jupiter.api.io.TempDir Path tmpDir)
      throws Exception {
    Path scenario = tmpDir.resolve("scenario.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "cli-replay-test"
        network: "sandbox"
        seed: 424242
        participants:
          - id: "bank-a"
            accounts:
              - reference: "ACC-1"
                initialBalance: "500.00"
                currency: "USD"
          - id: "bank-b"
            accounts:
              - reference: "ACC-2"
                initialBalance: "100.00"
                currency: "USD"
        faultRules:
          - id: "fault-timeout-bank-b-credit"
            target: "bank-b"
            stage: "CREDIT"
            type: "TIMEOUT"
            behavior: "RESPONSE_LOST_AFTER_PROCESSING"
            times: 1
        steps:
          - step: 1
            action: "TRANSFER"
            transactionId: "tx-cli-001"
            idempotencyKey: "idem-cli-001"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "50.00"
            currency: "USD"
            expectedState: "UNKNOWN"
            expectedPendingAction: "RETRY_CREDIT"
          - step: 2
            action: "RESOLVE"
            transactionId: "tx-cli-001"
            expectedState: "COMPLETED"
        assertions:
          balances:
            - account: "bank-a:ACC-1"
              expectedBalance: "450.00"
            - account: "bank-b:ACC-2"
              expectedBalance: "150.00"
        """);

    Result result = run("scenario", "run", scenario.toString(), "--verify-replay");
    assertThat(result.exit()).isZero();
    assertThat(result.out())
        .contains("cli-replay-test")
        .contains("bank-a:ACC-1 = 450.00")
        .contains("Replay verification PASSED")
        .contains("Scenario & Replay Verification PASSED");

    Result jsonResult = run("scenario", "run", scenario.toString(), "--verify-replay", "--json");
    assertThat(jsonResult.exit()).isZero();
    assertThat(jsonResult.out())
        .contains("\"replayVerified\":true")
        .contains("\"replayEquivalent\":true")
        .contains("\"passed\":true");
  }

  @Test
  void scenarioRunRejectsBadFlagsAndFailedAssertions(@org.junit.jupiter.api.io.TempDir Path tmpDir)
      throws Exception {
    Path badBalance = tmpDir.resolve("bad-balance.yaml");
    Files.writeString(
        badBalance,
        """
        version: "finsim/scenario/v1"
        name: "cli-fail-test"
        network: "sandbox"
        seed: 100
        participants:
          - id: "bank-a"
            accounts:
              - reference: "ACC-1"
                initialBalance: "100.00"
                currency: "USD"
          - id: "bank-b"
            accounts:
              - reference: "ACC-2"
                initialBalance: "0.00"
                currency: "USD"
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "10.00"
            currency: "USD"
            expectedState: "COMPLETED"
        assertions:
          balances:
            - account: "bank-a:ACC-1"
              expectedBalance: "999.00"
        """);

    Result failed = run("scenario", "run", badBalance.toString());
    assertThat(failed.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(failed.out()).contains("Balance assertion failed");

    Result conflictingFlags =
        run("scenario", "run", badBalance.toString(), "--live", "--verify-replay");
    assertThat(conflictingFlags.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(conflictingFlags.err()).contains("cannot be combined with --live");
  }

  @Test
  void scenarioRunLiveModeSupportsStageTargetedAndResponseLostFaultRules(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path stagedScenario = tmpDir.resolve("staged-lost-ack.yaml");
    Files.writeString(
        stagedScenario,
        """
        version: "finsim/scenario/v1"
        name: "staged-live-lost-ack"
        network: "sandbox"
        seed: 10
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "100.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        faultRules:
          - id: "f-stage"
            target: "bank-b"
            stage: "CREDIT"
            type: "TIMEOUT"
            behavior: "RESPONSE_LOST_AFTER_PROCESSING"
            times: 1
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "10.00"
            currency: "USD"
            expectedState: "UNKNOWN"
            expectedPendingAction: "RETRY_CREDIT"
          - step: 2
            action: "RESOLVE"
            expectedState: "COMPLETED"
        assertions:
          trace:
            mustIncludeEvents:
              - kind: "FAULT_INJECTED"
                faultId: "f-stage"
              - kind: "STATE_CHANGE"
                toState: "COMPLETED"
        """);

    List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    AtomicReference<String> faultPostBody = new AtomicReference<>();
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
          calls.add(route);
          String resp;
          int code;
          if ("POST /api/v1/faults".equals(route)) {
            faultPostBody.set(
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            code = 201;
            resp =
                "{\"faultId\":\"srv-uuid-stage-1\",\"target\":\"bank-b\",\"stage\":\"CREDIT\",\"type\":\"TIMEOUT\",\"behavior\":\"RESPONSE_LOST_AFTER_PROCESSING\"}";
          } else if ("POST /api/v1/networks/sandbox/transfers".equals(route)) {
            code = 201;
            resp =
                "{\"transactionId\":\"tx-staged-1\",\"state\":\"UNKNOWN\",\"pendingAction\":\"RETRY_CREDIT\"}";
          } else if ("POST /api/v1/transfers/tx-staged-1/resolve".equals(route)) {
            code = 200;
            resp =
                "{\"transactionId\":\"tx-staged-1\",\"state\":\"COMPLETED\",\"pendingAction\":\"NONE\"}";
          } else if ("GET /api/v1/transfers/tx-staged-1/trace".equals(route)) {
            code = 200;
            resp =
                "{\"transactionId\":\"tx-staged-1\",\"events\":[{\"kind\":\"FAULT_INJECTED\",\"stage\":\"credit_destination\",\"target\":\"bank-b\",\"faultId\":\"srv-uuid-stage-1\"},{\"kind\":\"STATE_CHANGE\",\"stage\":\"resolve_credit\",\"fromState\":\"UNKNOWN\",\"toState\":\"COMPLETED\"}]}";
          } else if ("DELETE /api/v1/faults/srv-uuid-stage-1".equals(route)) {
            code = 204;
            resp = "";
          } else {
            code = 404;
            resp = "{}";
          }
          byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(code, code == 204 ? -1 : bytes.length);
          if (code != 204) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
        });
    server.start();
    String baseUrl = "http://localhost:" + server.getAddress().getPort();

    Result stageOk =
        run("scenario", "run", stagedScenario.toString(), "--live", "--finsim", baseUrl);
    assertThat(stageOk.exit()).isZero();
    assertThat(stageOk.out()).contains("Scenario PASSED.");
    assertThat(faultPostBody.get())
        .contains("\"stage\":\"CREDIT\"")
        .contains("\"behavior\":\"RESPONSE_LOST_AFTER_PROCESSING\"")
        .doesNotContain("\"faultId\"");
    assertThat(calls)
        .contains(
            "POST /api/v1/faults",
            "POST /api/v1/networks/sandbox/transfers",
            "POST /api/v1/transfers/tx-staged-1/resolve",
            "GET /api/v1/transfers/tx-staged-1/trace",
            "DELETE /api/v1/faults/srv-uuid-stage-1");
  }

  @Test
  void scenarioRunLiveModeExecutesBasicTimeoutRuleAgainstRestApi(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path liveScenario = tmpDir.resolve("live.yaml");
    Files.writeString(
        liveScenario,
        """
        version: "finsim/scenario/v1"
        name: "live-ok"
        network: "sandbox"
        seed: 11
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "100.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        faultRules:
          - id: "f-live"
            target: "bank-b"
            type: "TIMEOUT"
            times: 1
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "10.00"
            currency: "USD"
            expectedState: "UNKNOWN"
            expectedPendingAction: "RETRY_CREDIT"
          - step: 2
            action: "RESOLVE"
            expectedState: "COMPLETED"
        assertions:
          trace:
            mustIncludeEvents:
              - kind: "FAULT_INJECTED"
                faultId: "f-live"
              - kind: "STATE_CHANGE"
                toState: "COMPLETED"
        """);

    List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    AtomicReference<String> faultPostBody = new AtomicReference<>();
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
          calls.add(route);
          String resp;
          int code;
          if ("POST /api/v1/faults".equals(route)) {
            faultPostBody.set(
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            code = 201;
            resp = "{\"faultId\":\"srv-uuid-1234\",\"target\":\"bank-b\",\"type\":\"TIMEOUT\"}";
          } else if ("POST /api/v1/networks/sandbox/transfers".equals(route)) {
            code = 201;
            resp =
                "{\"transactionId\":\"tx-live-1\",\"state\":\"UNKNOWN\",\"pendingAction\":\"RETRY_CREDIT\"}";
          } else if ("POST /api/v1/transfers/tx-live-1/resolve".equals(route)) {
            code = 200;
            resp =
                "{\"transactionId\":\"tx-live-1\",\"state\":\"COMPLETED\",\"pendingAction\":\"NONE\"}";
          } else if ("GET /api/v1/transfers/tx-live-1/trace".equals(route)) {
            code = 200;
            resp =
                "{\"transactionId\":\"tx-live-1\",\"events\":[{\"kind\":\"FAULT_INJECTED\",\"stage\":\"credit_destination\",\"target\":\"bank-b\",\"faultId\":\"srv-uuid-1234\"},{\"kind\":\"STATE_CHANGE\",\"stage\":\"resolve_credit\",\"fromState\":\"UNKNOWN\",\"toState\":\"COMPLETED\"}]}";
          } else if ("DELETE /api/v1/faults/srv-uuid-1234".equals(route)) {
            code = 204;
            resp = "";
          } else {
            code = 404;
            resp = "{}";
          }
          byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(code, code == 204 ? -1 : bytes.length);
          if (code != 204) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
        });
    server.start();
    String baseUrl = "http://localhost:" + server.getAddress().getPort();

    Result liveOk = run("scenario", "run", liveScenario.toString(), "--live", "--finsim", baseUrl);
    assertThat(liveOk.exit()).isZero();
    assertThat(liveOk.out()).contains("Scenario PASSED.");
    assertThat(faultPostBody.get()).doesNotContain("\"faultId\"");
    assertThat(calls)
        .contains(
            "POST /api/v1/faults",
            "POST /api/v1/networks/sandbox/transfers",
            "POST /api/v1/transfers/tx-live-1/resolve",
            "GET /api/v1/transfers/tx-live-1/trace",
            "DELETE /api/v1/faults/srv-uuid-1234")
        .doesNotContain("DELETE /api/v1/faults/f-live");
  }

  @Test
  void liveScenarioEncodesNetworkTransactionAndFaultIds(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("special-ids.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "special-id-live"
        network: "net #?%[]"
        seed: 12
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "100.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        faultRules:
          - id: "f-live"
            target: "bank-b"
            type: "TIMEOUT"
            times: 1
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "10.00"
            currency: "USD"
          - step: 2
            action: "RESOLVE"
        """);

    String transactionId = "tx #?%[]";
    String encodedTransactionId = "tx%20%23%3F%25%5B%5D";
    String encodedNetwork = "net%20%23%3F%25%5B%5D";
    String encodedFaultId = "fault%20%23%3F%25%5B%5D";
    List<String> routes = new java.util.concurrent.CopyOnWriteArrayList<>();
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath();
          routes.add(route);
          String body;
          int status;
          if ("POST /api/v1/faults".equals(route)) {
            body = "{\"faultId\":\"fault #?%[]\"}";
            status = 201;
          } else if (("POST /api/v1/networks/" + encodedNetwork + "/transfers").equals(route)) {
            body =
                "{\"transactionId\":\""
                    + transactionId
                    + "\",\"state\":\"UNKNOWN\",\"pendingAction\":\"RETRY_CREDIT\"}";
            status = 201;
          } else if (("POST /api/v1/transfers/" + encodedTransactionId + "/resolve")
              .equals(route)) {
            body =
                "{\"transactionId\":\""
                    + transactionId
                    + "\",\"state\":\"COMPLETED\",\"pendingAction\":\"NONE\"}";
            status = 200;
          } else if (("GET /api/v1/transfers/" + encodedTransactionId + "/trace").equals(route)) {
            body = "{\"transactionId\":\"" + transactionId + "\",\"events\":[]}";
            status = 200;
          } else if (("DELETE /api/v1/faults/" + encodedFaultId).equals(route)) {
            body = "";
            status = 204;
          } else {
            body = "{}";
            status = 404;
          }
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
          if (status != 204) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
        });
    server.start();
    String baseUrl = "http://localhost:" + server.getAddress().getPort();

    Result result = run("scenario", "run", scenario.toString(), "--live", "--finsim", baseUrl);

    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("Scenario PASSED.");
    assertThat(routes)
        .contains(
            "POST /api/v1/faults",
            "POST /api/v1/networks/" + encodedNetwork + "/transfers",
            "GET /api/v1/transfers/" + encodedTransactionId + "/trace",
            "POST /api/v1/transfers/" + encodedTransactionId + "/resolve",
            "DELETE /api/v1/faults/" + encodedFaultId);
  }

  @Test
  void scenarioRunSupportsAdvanceTimeInReplayAndRejectsAdvanceTimeInLiveMode(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path timeScenario = tmpDir.resolve("time-travel.yaml");
    Files.writeString(
        timeScenario,
        """
        version: "finsim/scenario/v1"
        name: "cli-virtual-clock"
        network: "sandbox"
        seed: 27
        startTime: "2026-01-01T00:00:00Z"
        participants:
          - id: "bank-a"
            accounts:
              - reference: "ACC-1"
                initialBalance: "200.00"
                currency: "USD"
          - id: "bank-b"
            accounts:
              - reference: "ACC-2"
                initialBalance: "0.00"
                currency: "USD"
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "25.00"
            currency: "USD"
          - step: 2
            action: "ADVANCE_TIME"
            advanceBy: "P7D"
        """);

    Result replayOk = run("scenario", "run", timeScenario.toString(), "--verify-replay");
    assertThat(replayOk.exit()).isZero();
    assertThat(replayOk.out()).contains("Scenario & Replay Verification PASSED.");

    Result liveRejected = run("scenario", "run", timeScenario.toString(), "--live");
    assertThat(liveRejected.exit()).isEqualTo(CommandLine.ExitCode.USAGE);
    assertThat(liveRejected.err()).contains("ADVANCE_TIME").contains("not --live");
  }

  @Test
  void liveScenarioPreservesMultiTransferTracesHonorsTargetStepParsesMetadataAndWarnsBalances(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("multi-transfer-live.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "multi-transfer-target-step"
        network: "sandbox"
        seed: 99
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "500.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "100.00", currency: "USD" }]
        faultRules:
          - id: "f-step1"
            target: "bank-b"
            type: "TIMEOUT"
            times: 1
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "20.00"
            currency: "USD"
            expectedState: "UNKNOWN"
            expectedPendingAction: "RETRY_CREDIT"
          - step: 2
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "15.00"
            currency: "USD"
            expectedState: "COMPLETED"
          - step: 3
            action: "RESOLVE"
            targetStep: 1
            expectedState: "COMPLETED"
        assertions:
          balances:
            - account: "bank-a:ACC-1"
              expectedBalance: "465.00"
          trace:
            mustIncludeEvents:
              - kind: "FAULT_INJECTED"
                faultId: "f-step1"
              - kind: "OUTBOUND_CALL"
                stage: "second_transfer_leg"
                target: "bank-b"
              - kind: "STATE_CHANGE"
                stage: "resolve_credit"
                toState: "COMPLETED"
        """);

    List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    java.util.concurrent.atomic.AtomicBoolean resolvedFirst =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    java.util.concurrent.atomic.AtomicInteger transferSeq =
        new java.util.concurrent.atomic.AtomicInteger(0);

    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
          calls.add(route);
          String resp;
          int code;
          if ("POST /api/v1/faults".equals(route)) {
            code = 201;
            resp = "{\"faultId\":\"srv-fault-1\",\"target\":\"bank-b\",\"type\":\"TIMEOUT\"}";
          } else if ("POST /api/v1/networks/sandbox/transfers".equals(route)) {
            int n = transferSeq.incrementAndGet();
            code = 201;
            resp =
                n == 1
                    ? "{\"transactionId\":\"tx-first\",\"state\":\"UNKNOWN\",\"pendingAction\":\"RETRY_CREDIT\"}"
                    : "{\"transactionId\":\"tx-second\",\"state\":\"COMPLETED\",\"pendingAction\":\"NONE\"}";
          } else if ("POST /api/v1/transfers/tx-first/resolve".equals(route)) {
            resolvedFirst.set(true);
            code = 200;
            resp =
                "{\"transactionId\":\"tx-first\",\"state\":\"COMPLETED\",\"pendingAction\":\"NONE\"}";
          } else if ("GET /api/v1/transfers/tx-first/trace".equals(route)) {
            code = 200;
            resp =
                resolvedFirst.get()
                    ? "{\"transactionId\":\"tx-first\",\"events\":[{\"at\":\"2026-12-02T10:00:00Z\",\"virtualAt\":\"2026-12-03T00:00:00Z\",\"kind\":\"FAULT_INJECTED\",\"stage\":\"credit_destination\",\"target\":\"bank-b\",\"faultId\":\"srv-fault-1\",\"httpMethod\":\"POST\",\"requestPath\":\"/finsim/v1/payments\",\"durationMs\":12},{\"at\":\"2026-12-02T10:00:05Z\",\"kind\":\"STATE_CHANGE\",\"stage\":\"resolve_credit\",\"fromState\":\"UNKNOWN\",\"toState\":\"COMPLETED\"}]}"
                    : "{\"transactionId\":\"tx-first\",\"events\":[{\"at\":\"2026-12-02T10:00:00Z\",\"kind\":\"FAULT_INJECTED\",\"stage\":\"credit_destination\",\"target\":\"bank-b\",\"faultId\":\"srv-fault-1\"}]}";
          } else if ("GET /api/v1/transfers/tx-second/trace".equals(route)) {
            code = 200;
            resp =
                "{\"transactionId\":\"tx-second\",\"events\":[{\"at\":\"2026-12-02T10:00:02Z\",\"kind\":\"OUTBOUND_CALL\",\"stage\":\"second_transfer_leg\",\"target\":\"bank-b\",\"httpMethod\":\"POST\",\"requestPath\":\"/finsim/v1/payments\",\"durationMs\":8}]}";
          } else if ("DELETE /api/v1/faults/srv-fault-1".equals(route)) {
            code = 204;
            resp = "";
          } else {
            code = 404;
            resp = "{}";
          }
          byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(code, code == 204 ? -1 : bytes.length);
          if (code != 204) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
        });
    server.start();
    String baseUrl = "http://localhost:" + server.getAddress().getPort();

    Result result = run("scenario", "run", scenario.toString(), "--live", "--finsim", baseUrl);

    assertThat(result.err()).contains("skipping 1 balance assertion(s) in --live mode");
    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_INCOMPLETE);
    assertThat(result.out()).contains("Scenario INCOMPLETE").doesNotContain("Scenario PASSED");
    assertThat(calls)
        .contains("POST /api/v1/transfers/tx-first/resolve")
        .doesNotContain("POST /api/v1/transfers/tx-second/resolve");

    // Verify fetchTraceEvents populates at, virtualAt, httpMethod, requestPath, and durationMs.
    java.util.Map<String, List<io.github.mhnuk2007.finsim.sim.TraceEvent>> parsed =
        new java.util.LinkedHashMap<>();
    ScenarioCommand.Run.fetchTraceEvents(new FinSimClient(baseUrl), "tx-first", parsed);
    assertThat(parsed.get("tx-first")).hasSize(2);
    io.github.mhnuk2007.finsim.sim.TraceEvent evt = parsed.get("tx-first").get(0);
    assertThat(evt.at()).isEqualTo(java.time.Instant.parse("2026-12-02T10:00:00Z"));
    assertThat(evt.virtualAt()).isEqualTo(java.time.Instant.parse("2026-12-03T00:00:00Z"));
    assertThat(evt.httpMethod()).isEqualTo("POST");
    assertThat(evt.requestPath()).isEqualTo("/finsim/v1/payments");
    assertThat(evt.durationMs()).isEqualTo(12L);
  }

  @Test
  void liveScenarioWithSkippedBalancesReportsIncompleteJson(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("live-incomplete.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "live-incomplete"
        network: "sandbox"
        seed: 13
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "100.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "10.00"
            currency: "USD"
            expectedState: "COMPLETED"
        assertions:
          balances:
            - account: "bank-a:ACC-1"
              expectedBalance: "90.00"
            - account: "bank-b:ACC-2"
              expectedBalance: "10.00"
        """);
    String url = stubFinSim(201, "{\"transactionId\":\"tx-incomplete\",\"state\":\"COMPLETED\"}");
    Result result =
        run("scenario", "run", scenario.toString(), "--live", "--json", "--finsim", url);
    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_INCOMPLETE);
    assertThat(result.out())
        .contains("\"passed\":false")
        .contains("\"status\":\"INCOMPLETE\"")
        .contains("\"incomplete\":true")
        .contains("\"skippedBalanceAssertions\":2");
  }

  @Test
  void networksCreateSendsEscapedDefinitionAndPrintsCreatedResponse() throws Exception {
    String response = "{\"id\":\"custom-net\",\"provenance\":\"SYNTHETIC\"}";
    String url = stubFinSim(201, response);
    Result result =
        run(
            "networks",
            "create",
            "--finsim",
            url,
            "--id",
            "custom-net",
            "--name",
            "Custom \"Network\"\\\n",
            "--currencies",
            "USD, EUR",
            "--json");
    assertThat(result.exit()).isZero();
    assertThat(result.err()).isEmpty();
    assertThat(result.out()).isEqualTo(response + System.lineSeparator());
    assertThat(lastMethod.get()).isEqualTo("POST");
    assertThat(lastPath.get()).isEqualTo("/api/v1/networks");
    assertThat(lastBody.get())
        .isEqualTo(
            "{\"id\":\"custom-net\",\"name\":\"Custom \\\"Network\\\"\\\\\\n\",\"currencies\":[\"USD\",\"EUR\"]}");
    assertThat(lastIdempotencyKey.get()).isNull();
  }

  @Test
  void networksCreatePrintsReplayWithShortJsonOption() throws Exception {
    String response = "{\"id\":\"custom-net\"}";
    Result result =
        run(
            "networks",
            "create",
            "--finsim",
            stubFinSim(200, response),
            "--id",
            "custom-net",
            "--name",
            "Custom",
            "--currencies",
            "USD",
            "-j");
    assertThat(result.exit()).isZero();
    assertThat(result.out()).isEqualTo(response + System.lineSeparator());
    assertThat(result.err()).isEmpty();
  }

  @Test
  void networksCreateReportsConflictOnStderr() throws Exception {
    Result result =
        run(
            "networks",
            "create",
            "--finsim",
            stubFinSim(409, "{\"code\":\"NETWORK_ALREADY_EXISTS\",\"message\":\"Conflict\"}"),
            "--id",
            "custom-net",
            "--name",
            "Custom",
            "--currencies",
            "USD");
    assertThat(result.exit()).isEqualTo(1);
    assertThat(result.out()).isEmpty();
    assertThat(result.err()).contains("409", "NETWORK_ALREADY_EXISTS");
  }

  @Test
  void networksCreateRequiresEachDefinitionOption() {
    for (String[] args :
        List.of(
            new String[] {"networks", "create", "--name", "Custom", "--currencies", "USD"},
            new String[] {"networks", "create", "--id", "custom-net", "--currencies", "USD"},
            new String[] {"networks", "create", "--id", "custom-net", "--name", "Custom"})) {
      assertThat(run(args).exit()).isEqualTo(2);
    }
    Result help = run("networks", "create", "--help");
    assertThat(help.exit()).isZero();
    assertThat(help.out()).contains("--id", "--name", "--currencies", "--finsim", "--json");
  }

  @Test
  void liveJsonRunWithAssertionFailureAndSkippedBalancesFailsWithFailedStatus(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("live-fail-skipped.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "live-fail-skipped"
        network: "sandbox"
        seed: 1
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "10.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "1.00"
            currency: "USD"
            expectedState: "FAILED"
        assertions:
          balances:
            - account: "bank-a:ACC-1"
              expectedBalance: "9.00"
        """);
    String url = stubFinSim(200, "{\"transactionId\":\"tx-live-1\",\"state\":\"COMPLETED\"}");

    Result result =
        run("scenario", "run", scenario.toString(), "--live", "--finsim", url, "--json");

    assertThat(result.exit()).isEqualTo(FinSimCli.EXIT_FAILED);
    assertThat(result.out())
        .contains("\"status\":\"FAILED\"")
        .contains("\"passed\":false")
        .contains("\"skippedBalanceAssertions\":1");
  }

  @Test
  void liveJsonRunWithNoBalanceAssertionsAndPassingStepsIsPassed(
      @org.junit.jupiter.api.io.TempDir Path tmpDir) throws Exception {
    Path scenario = tmpDir.resolve("live-pass.yaml");
    Files.writeString(
        scenario,
        """
        version: "finsim/scenario/v1"
        name: "live-pass"
        network: "sandbox"
        seed: 1
        participants:
          - id: "bank-a"
            accounts: [{ reference: "ACC-1", initialBalance: "10.00", currency: "USD" }]
          - id: "bank-b"
            accounts: [{ reference: "ACC-2", initialBalance: "0.00", currency: "USD" }]
        steps:
          - step: 1
            action: "TRANSFER"
            from: "bank-a:ACC-1"
            to: "bank-b:ACC-2"
            amount: "1.00"
            currency: "USD"
            expectedState: "COMPLETED"
        """);
    String url = stubFinSim(200, "{\"transactionId\":\"tx-live-2\",\"state\":\"COMPLETED\"}");

    Result result =
        run("scenario", "run", scenario.toString(), "--live", "--finsim", url, "--json");

    assertThat(result.exit()).isZero();
    assertThat(result.out())
        .contains("\"status\":\"PASSED\"")
        .contains("\"passed\":true")
        .contains("\"incomplete\":false")
        .contains("\"skippedBalanceAssertions\":0");
  }
}
