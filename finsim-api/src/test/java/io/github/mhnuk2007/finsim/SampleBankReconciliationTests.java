package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.simulation.SimulationLifecycleService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(
    properties = {
      "FINSIM_BANK_A_URL=http://127.0.0.1:19001",
      "FINSIM_BANK_B_URL=http://127.0.0.1:19002"
    })
@Import(TestcontainersConfiguration.class)
@EnabledIfEnvironmentVariable(named = "FINSIM_RECONCILIATION_JAR", matches = ".+")
class SampleBankReconciliationTests {
  @Autowired SimulationLifecycleService lifecycle;
  @Autowired LedgerService ledger;
  @Autowired TransferService transfers;

  private static final AccountRef SENDER = AccountRef.of("bank-a", "ACC-1");
  private static final AccountRef RECIPIENT = AccountRef.of("bank-b", "ACC-2");

  @ParameterizedTest(name = "{0} sample balances across a platform reset")
  @CsvSource({"java,1000,100", "python,500,100", "node,1000,250", "go,500,100"})
  void reconcilesByRun(String sample, BigDecimal initialA, BigDecimal initialB) throws Exception {
    try (Bank a = Bank.start(sample, 19001);
        Bank b = Bank.start(sample, 19002)) {
      a.awaitReady();
      b.awaitReady();
      String run = lifecycle.resetToBaseline().simulationRunId();
      Balances from = read(run, SENDER, a);
      Balances to = read(run, RECIPIENT, b);
      from.checkOpening(initialA, "1000");
      to.checkOpening(initialB, "250");

      Payment payment = settle();
      Balances settledA = read(run, SENDER, a);
      Balances settledB = read(run, RECIPIENT, b);
      settledA.checkMovement(from, "-100");
      settledB.checkMovement(to, "100");
      replay(payment);
      assertThat(read(run, SENDER, a)).isEqualTo(settledA);
      assertThat(read(run, RECIPIENT, b)).isEqualTo(settledB);

      // Leave both bank processes running. Inspect the new run before sending anything else.
      String next = lifecycle.resetToBaseline().simulationRunId();
      assertThat(next).isNotEqualTo(run);
      assertThat(lifecycle.status().activeRunId()).isEqualTo(next);
      Balances resetA = read(next, SENDER, a);
      Balances resetB = read(next, RECIPIENT, b);
      resetA.checkOpening(settledA.bank(), "1000");
      resetB.checkOpening(settledB.bank(), "250");

      replay(settle());
      read(next, SENDER, a).checkMovement(resetA, "-100");
      read(next, RECIPIENT, b).checkMovement(resetB, "100");
      for (String id : new String[] {run, next}) {
        assertThat(ledger.auditRunBalances(id).balancedAcrossAllAccounts()).isTrue();
      }
    }
  }

  private static final CreateTransferRequest REQUEST =
      new CreateTransferRequest(
          new AccountRefDto("bank-a", "ACC-1"),
          new AccountRefDto("bank-b", "ACC-2"),
          new MoneyDto("100.00", "USD"),
          "RECONCILIATION");

  private record Payment(String key, String id) {}

  private Payment settle() {
    String key = UUID.randomUUID().toString();
    var payment = transfers.executeTransfer("sandbox", key, REQUEST);
    assertThat(payment.isReplay()).isFalse();
    assertThat(payment.transfer().getState()).isEqualTo(TransferState.COMPLETED);
    return new Payment(key, payment.transfer().getId());
  }

  private void replay(Payment original) {
    var replay = transfers.executeTransfer("sandbox", original.key(), REQUEST);
    assertThat(replay.isReplay()).isTrue();
    assertThat(replay.transfer().getId()).isEqualTo(original.id());
  }

  private Balances read(String run, AccountRef account, Bank bank) throws Exception {
    BigDecimal projection =
        ledger.findAccountBalance(run, account, "USD").orElseThrow().settledBalance();
    String amount =
        JsonPath.read(bank.get("/sample/accounts"), "$['" + account.accountReference() + "']");
    return new Balances(new BigDecimal(amount), projection);
  }

  private record Balances(BigDecimal bank, BigDecimal platform) {
    void checkOpening(BigDecimal expectedBank, String expectedPlatform) {
      assertThat(bank).as("participant opening").isEqualByComparingTo(expectedBank);
      assertThat(platform).as("platform opening").isEqualByComparingTo(expectedPlatform);
    }

    void checkMovement(Balances opening, String expected) {
      BigDecimal delta = bank.subtract(opening.bank);
      assertThat(delta).as("participant movement").isEqualByComparingTo(expected);
      assertThat(platform.subtract(opening.platform))
          .as("platform movement")
          .isEqualByComparingTo(delta);
    }
  }

  private record Bank(Process process, int port) implements AutoCloseable {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static Bank start(String sample, int port) throws IOException {
      // Never use a participant that was already running on a fixture port.
      try (var socket = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
        assertThat(socket.isBound()).isTrue();
      }
      String number = Integer.toString(port);
      ProcessBuilder command =
          switch (sample) {
            case "java" ->
                new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-jar",
                    System.getenv("FINSIM_RECONCILIATION_JAR"),
                    "--server.address=127.0.0.1",
                    "--server.port=" + number,
                    "--spring.profiles.active=" + (port == 19002 ? "bank-b" : "default"));
            case "python" -> new ProcessBuilder("python3", "reconciliation.py", number);
            case "node" -> new ProcessBuilder("node", "dist/test/reconciliation.js", number);
            case "go" ->
                new ProcessBuilder(
                    "build/reconciliation.test", "-test.run=^TestReconciliationServer$");
            default -> throw new IllegalArgumentException(sample);
          };
      command.directory(Path.of("..", "samples", "bank-" + sample).toFile());
      command.environment().put("FINSIM_RECONCILIATION_PORT", number);
      return new Bank(command.inheritIO().start(), port);
    }

    void awaitReady() {
      await()
          .atMost(Duration.ofSeconds(60))
          .failFast("Bank exited", () -> !process.isAlive())
          .ignoreExceptionsInstanceOf(IOException.class)
          .until(
              () -> "UP".equals(JsonPath.read(get("/finsim/v1/institution/health"), "$.status")));
    }

    String get(String path) throws IOException, InterruptedException {
      var request =
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
              .timeout(Duration.ofSeconds(3))
              .GET()
              .build();
      var response = HTTP.send(request, BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(200);
      return response.body();
    }

    @Override
    public void close() throws InterruptedException {
      process.destroy();
      if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
        process.destroyForcibly().waitFor();
      }
    }
  }
}
