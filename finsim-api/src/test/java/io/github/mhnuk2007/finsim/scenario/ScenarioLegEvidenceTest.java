package io.github.mhnuk2007.finsim.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import io.github.mhnuk2007.finsim.sim.ScenarioDefinition;
import io.github.mhnuk2007.finsim.sim.ScenarioExecutor.StepOutcome;
import io.github.mhnuk2007.finsim.sim.ScenarioParser;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ScenarioLegEvidenceTest {
  private static final String DEBIT = "http://bank-a/finsim/v1/payments";
  private static final String CREDIT = "http://bank-b/finsim/v1/payments";
  private static final String DEBIT_STATUS = DEBIT + "/tx?leg=DEBIT";
  private static final String CREDIT_STATUS = CREDIT + "/tx?leg=CREDIT";
  private static final String COMPLETED =
      """
      {"transactionId":"tx","direction":"CREDIT","status":"COMPLETED","provenance":"SYNTHETIC"}
      """;
  private static final String DEBITED = COMPLETED.replace("CREDIT", "DEBIT");

  private final ScenarioDefinition scenario =
      new ScenarioParser()
          .parseYaml(
              """
              version: "finsim/scenario/v1"
              name: "credit-evidence"
              network: "sandbox"
              seed: 358
              participants:
                - id: "bank-a"
                  accounts: [{ reference: "ACC-1", initialBalance: "500.00", currency: "USD" }]
                - id: "bank-b"
                  accounts: [{ reference: "ACC-2", initialBalance: "100.00", currency: "USD" }]
              steps:
                - step: 1
                  action: "TRANSFER"
                  from: "bank-a:ACC-1"
                  to: "bank-b:ACC-2"
                  amount: "50.00"
                  currency: "USD"
                - step: 2
                  action: "RESOLVE"
                  targetStep: 1
              """);

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final ScenarioHttpAdapter adapter =
      ScenarioHttpAdapter.forParticipants(
          Map.of("bank-a", "http://bank-a", "bank-b", "http://bank-b"), builder);

  @ParameterizedTest
  @CsvSource({
    "other, CREDIT, SYNTHETIC, COMPLETED",
    "tx, DEBIT, SYNTHETIC, COMPLETED",
    "tx, CREDIT, REAL, COMPLETED",
    "tx, CREDIT, SYNTHETIC, REJECTED",
    "tx, CREDIT, SYNTHETIC, completed",
    "tx, CREDIT, SYNTHETIC, PENDING",
    "tx, CREDIT, SYNTHETIC, ACCEPTED"
  })
  void unconfirmedCreditCannotSettleOrReverse(
      String id, String direction, String provenance, String status) {
    String body =
        """
        {"transactionId":"%s","direction":"%s","provenance":"%s","status":"%s"}
        """
            .formatted(id, direction, provenance, status);
    assertUncertainCredit(200, body);
  }

  @ParameterizedTest
  @CsvSource({
    "200, ''",
    "204, ''",
    "200, '{'",
    "200, '{}'",
    "404, ''",
    "404, 'not JSON'",
    "404, '{\"code\":\"LEG_NOT_FOUND\",\"message\":42}'",
    "404, '{\"code\":\"NOT_FOUND\",\"message\":\"Wrong route\"}'",
    "404, '{\"code\":\"LEG_NOT_FOUND\"}'",
    "404, '{\"code\":\"LEG_NOT_FOUND\",\"message\":\" \"}'",
    "503, '{\"code\":\"LEG_NOT_FOUND\",\"message\":\"unavailable\"}'",
    "422, 'malformed rejection'"
  })
  void ambiguousHttpReplyCannotAuthorizeResend(int status, String body) {
    assertUncertainCredit(status, body);
  }

  @Test
  void redirectBodyCannotConfirmCredit() {
    assertUncertainCredit(302, COMPLETED);
  }

  @Test
  void unrelatedDebitLookupDoesNotRejectTheTransferOrSendCredit() {
    reply(HttpMethod.POST, DEBIT, 504, "");
    reply(HttpMethod.GET, DEBIT_STATUS, 404, "{\"code\":\"NOT_FOUND\",\"message\":\"route\"}");

    adapter.initialize(scenario);
    adapter.executeTransfer(scenario.steps().getFirst(), "tx", "key-358");
    assertThat(adapter.executeResolve(scenario.steps().get(1), "tx").state()).isEqualTo("UNKNOWN");
    assertThat(adapter.balances().get("bank-a:ACC-1")).isEqualByComparingTo("500.00");
    assertThat(adapter.balances().get("bank-b:ACC-2")).isEqualByComparingTo("100.00");
    server.verify();
  }

  @Test
  void contractualDebitRejectionPreservesTheReason() {
    reply(HttpMethod.POST, DEBIT, 422, "{\"code\":\"AM04\",\"message\":\"Insufficient funds\"}");

    adapter.initialize(scenario);
    StepOutcome outcome = adapter.executeTransfer(scenario.steps().getFirst(), "tx", "key-358");
    assertThat(outcome.state()).isEqualTo("REJECTED");
    assertThat(outcome.reasonCode()).isEqualTo("AM04");
    assertThat(adapter.balances().get("bank-a:ACC-1")).isEqualByComparingTo("500.00");
    server.verify();
  }

  private void assertUncertainCredit(int status, String body) {
    reply(HttpMethod.POST, DEBIT, 201, DEBITED);
    reply(HttpMethod.POST, CREDIT, status, body);
    reply(HttpMethod.GET, DEBIT_STATUS, 200, DEBITED);
    reply(HttpMethod.GET, CREDIT_STATUS, status, body);
    // A later conclusive lookup must settle without another POST to either bank.
    reply(HttpMethod.GET, DEBIT_STATUS, 200, DEBITED);
    reply(HttpMethod.GET, CREDIT_STATUS, 200, COMPLETED);

    adapter.initialize(scenario);
    assertPending(adapter.executeTransfer(scenario.steps().getFirst(), "tx", "key-358"));
    assertPending(adapter.executeResolve(scenario.steps().get(1), "tx"));
    assertSettled();
  }

  @Test
  void onlyContractualAbsenceAllowsOneCreditRetry() {
    reply(HttpMethod.POST, DEBIT, 201, DEBITED);
    reply(HttpMethod.POST, CREDIT, 504, "");
    reply(HttpMethod.GET, DEBIT_STATUS, 200, DEBITED);
    reply(
        HttpMethod.GET,
        CREDIT_STATUS,
        404,
        """
        {"code":"LEG_NOT_FOUND","message":"Missing"}
        """);
    reply(HttpMethod.POST, CREDIT, 201, COMPLETED);

    adapter.initialize(scenario);
    assertPending(adapter.executeTransfer(scenario.steps().getFirst(), "tx", "key-358"));
    assertSettled();
  }

  private void assertPending(StepOutcome outcome) {
    assertThat(outcome.state()).isEqualTo("UNKNOWN");
    assertThat(outcome.pendingAction()).isEqualTo("RETRY_CREDIT");
    assertThat(adapter.balances().get("bank-a:ACC-1")).isEqualByComparingTo("450.00");
    assertThat(adapter.balances().get("bank-b:ACC-2")).isEqualByComparingTo("100.00");
  }

  private void assertSettled() {
    StepOutcome resolved = adapter.executeResolve(scenario.steps().get(1), "tx");
    assertThat(resolved.state()).isEqualTo("COMPLETED");
    assertThat(adapter.balances().get("bank-a:ACC-1")).isEqualByComparingTo("450.00");
    assertThat(adapter.balances().get("bank-b:ACC-2")).isEqualByComparingTo("150.00");
    server.verify();
  }

  private void reply(HttpMethod verb, String url, int status, String body) {
    server
        .expect(requestTo(url))
        .andExpect(method(verb))
        .andRespond(
            withStatus(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body));
  }
}
