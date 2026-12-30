package io.github.mhnuk2007.finsim.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TransferStageValidationTest {

  private static final AccountRef SOURCE = AccountRef.of("bank-a", "ACC-1");
  private static final AccountRef DEST = AccountRef.of("bank-b", "ACC-2");
  private static final Money AMOUNT = Money.of("100.00", "USD");
  private static final Instant BASE_TIME = Instant.parse("2026-11-08T10:00:00Z");

  private static Transfer newTransfer() {
    return Transfer.create(
        "tx-stage", "sandbox", "idemp-key-12345", SOURCE, DEST, AMOUNT, "ref", BASE_TIME);
  }

  @Test
  void rejectedAcceptWithInvalidStageLeavesAggregateUnchanged() {
    Instant later = BASE_TIME.plusSeconds(1);

    for (String invalidStage : new String[] {"", "   ", null}) {
      Transfer transfer = newTransfer();
      List<StageEntry> historyBefore = transfer.getStageHistory();
      Instant updatedBefore = transfer.getUpdatedAt();
      long versionBefore = transfer.getVersion();
      String stageBefore = transfer.getCurrentStage();

      assertThatThrownBy(() -> transfer.accept(invalidStage, later))
          .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);

      assertThat(transfer.getState()).isEqualTo(TransferState.CREATED);
      assertThat(transfer.getCurrentStage()).isEqualTo(stageBefore);
      assertThat(transfer.getUpdatedAt()).isEqualTo(updatedBefore);
      assertThat(transfer.getVersion()).isEqualTo(versionBefore);
      assertThat(transfer.getStageHistory()).isEqualTo(historyBefore);
      assertThat(transfer.getPendingAction()).isEqualTo(PendingAction.NONE);
      assertThat(transfer.getReasonCode()).isNull();

      // A valid transition still succeeds afterwards.
      transfer.accept("validation", later);
      assertThat(transfer.getState()).isEqualTo(TransferState.ACCEPTED);
      assertThat(transfer.getCurrentStage()).isEqualTo("validation");
      assertThat(transfer.getStageHistory()).hasSize(2);
    }
  }
}
