package io.github.mhnuk2007.finsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ReconciliationRequiredException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotResolvableException;
import io.github.mhnuk2007.finsim.transfer.TransferService;
import io.github.mhnuk2007.finsim.transfer.internal.TransferEntity;
import io.github.mhnuk2007.finsim.transfer.internal.TransferRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class StaleInProgressRecoveryIntegrationTests {

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:17-alpine")
          .withDatabaseName("finsim_stale")
          .withUsername("finsim")
          .withPassword("finsim");

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private TransferRepository transferRepository;
  @Autowired private TransferService transferService;
  @Autowired private LedgerService ledgerService;

  private void insertInProgress(String txId, String runId, String idemKey, Instant updatedAt) {
    jdbcTemplate.update(
        "INSERT INTO transfers (id, network_id, idempotency_key, state, current_stage,"
            + " from_institution, from_account, to_institution, to_account, amount, currency,"
            + " reference, provenance, created_at, updated_at, version, simulation_run_id)"
            + " VALUES (?, 'sandbox', ?, 'IN_PROGRESS', 'credit_destination', 'bank-a', 'ACC-1',"
            + " 'bank-b', 'ACC-2', 50.00000000, 'USD', 'REF-306', 'SYNTHETIC', ?, ?, 0, ?)",
        txId,
        idemKey,
        Timestamp.from(updatedAt),
        Timestamp.from(updatedAt),
        runId);
  }

  @Test
  @DisplayName("Issue #306: refuses to reclaim a fresh healthy IN_PROGRESS transfer")
  void refusesToReclaimHealthyInProgress() {
    String txId = "tx-306-fresh-" + UUID.randomUUID();
    String runId = "run-306-fresh-" + UUID.randomUUID();
    insertInProgress(txId, runId, "idem-" + txId, Instant.now());

    assertThatThrownBy(() -> transferService.resolveTransfer(txId))
        .isInstanceOf(TransferNotResolvableException.class)
        .hasMessageContaining("still IN_PROGRESS")
        .hasMessageContaining("credit_destination");
  }

  @Test
  @DisplayName(
      "Issue #306: same-key replay on stale IN_PROGRESS throws ReconciliationRequiredException")
  void sameKeyReplayOnStaleInProgressRequiresReconciliation() {
    String txId = "tx-306-replay-" + UUID.randomUUID();
    String idemKey = "idem-" + txId;
    String activeRun =
        jdbcTemplate.queryForObject(
            "SELECT active_run_id FROM simulation_state WHERE id = 1", String.class);
    insertInProgress(txId, activeRun, idemKey, Instant.now().minus(Duration.ofMinutes(5)));

    CreateTransferRequest req =
        new CreateTransferRequest(
            new AccountRefDto("bank-a", "ACC-1"),
            new AccountRefDto("bank-b", "ACC-2"),
            new MoneyDto("50.00", "USD"),
            "REF-306");

    assertThatThrownBy(() -> transferService.executeTransfer("sandbox", idemKey, req))
        .isInstanceOf(ReconciliationRequiredException.class)
        .hasMessageContaining("stale IN_PROGRESS")
        .hasMessageContaining("lastStage=credit_destination");
  }

  @Test
  @DisplayName("Issue #306: concurrent claimStaleInProgress allows exactly one worker to win")
  void concurrentClaimAllowsOnlyOneWinner() throws Exception {
    String txId = "tx-306-race-" + UUID.randomUUID();
    String runId = "run-306-race-" + UUID.randomUUID();
    Instant old = Instant.now().minus(Duration.ofMinutes(5));
    insertInProgress(txId, runId, "idem-" + txId, old);

    TransferEntity snapshot = transferRepository.findById(txId).orElseThrow();
    CountDownLatch start = new CountDownLatch(1);
    Instant now = Instant.now();
    Instant staleBefore = now.minus(Duration.ofSeconds(30));

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Integer> worker =
          () -> {
            start.await();
            return transferRepository.claimStaleInProgress(
                txId,
                TransferState.IN_PROGRESS,
                TransferState.UNKNOWN,
                staleBefore,
                snapshot.getVersion(),
                now);
          };
      Future<Integer> f1 = pool.submit(worker);
      Future<Integer> f2 = pool.submit(worker);
      start.countDown();
      int totalWon = f1.get() + f2.get();
      assertThat(totalWon).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName(
      "Issue #306: stale IN_PROGRESS interrupted after :settle journal recovers to COMPLETED in original run without duplicate postings")
  void recoversStaleInProgressAfterSettleJournalWithoutDuplicatePostings() {
    String txId = "tx-306-settle-" + UUID.randomUUID();
    String originalRunId = "run-306-orig-" + UUID.randomUUID();
    Instant old = Instant.now().minus(Duration.ofMinutes(5));
    insertInProgress(txId, originalRunId, "idem-" + txId, old);

    ledgerService.postEntry(
        new PostJournalCommand(
            originalRunId,
            txId,
            txId + ":settle",
            JournalEntryType.STANDARD,
            null,
            null,
            old,
            "Committed settle journal before crash",
            List.of(
                new PostingLine(
                    AccountRef.of("bank-a", "ACC-1"),
                    PostingDirection.DEBIT,
                    Money.of("50.00", "USD")),
                new PostingLine(
                    AccountRef.of("bank-b", "ACC-2"),
                    PostingDirection.CREDIT,
                    Money.of("50.00", "USD")))));

    Transfer recovered = transferService.resolveTransfer(txId);
    assertThat(recovered.getState()).isEqualTo(TransferState.COMPLETED);
    assertThat(ledgerService.listEntriesForTransaction(originalRunId, txId)).hasSize(1);
  }
}
