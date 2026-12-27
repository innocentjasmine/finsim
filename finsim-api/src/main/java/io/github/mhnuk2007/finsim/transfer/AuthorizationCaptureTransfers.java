package io.github.mhnuk2007.finsim.transfer;

import io.github.mhnuk2007.finsim.core.PendingAction;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.internal.TransferOrchestrator;
import io.github.mhnuk2007.finsim.transfer.internal.TransferRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferStageRepository;
import io.github.mhnuk2007.finsim.transfer.internal.TransferTraceRecorder;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Runs the regular participant workflow with local settlement delegated to the hold owner. */
@Component
public class AuthorizationCaptureTransfers {

  private final Clock clock;
  private final TransferRepository transfers;
  private final TransferStageRepository stages;
  private final TransferOrchestrator orchestrator;
  private final TransferTraceRecorder trace;

  public AuthorizationCaptureTransfers(
      Clock clock,
      TransferRepository transfers,
      TransferStageRepository stages,
      TransferOrchestrator orchestrator,
      TransferTraceRecorder trace) {
    this.clock = clock;
    this.transfers = transfers;
    this.stages = stages;
    this.orchestrator = orchestrator;
    this.trace = trace;
  }

  /** Pin the evidence used by the final ledger transaction, including the originating run. */
  public boolean lockVersion(String runId, Transfer transfer) {
    return transfers
        .lockCaptureVersion(runId, transfer.getId())
        .filter(version -> version == transfer.getVersion())
        .isPresent();
  }

  public Transfer get(String id) {
    return transfers.findById(id).orElseThrow().toDomain(stages.findByTransferIdOrderByIdAsc(id));
  }

  public Transfer settle(
      String id, String networkId, CreateTransferRequest request, Instant virtualAt) {
    return trace.atVirtualTime(
        virtualAt,
        () ->
            transfers
                .findById(id)
                .map(
                    entity -> {
                      Transfer transfer = entity.toDomain(stages.findByTransferIdOrderByIdAsc(id));
                      if (!transfer.settlesAuthorizationHold()) {
                        throw new IllegalStateException("Expected a hold settlement for " + id);
                      }
                      // Only the new owner can reach a prior worker's interrupted transfer.
                      // As in #306, reconcile participant evidence before any further delivery.
                      if (transfer.getState() == TransferState.IN_PROGRESS) {
                        Instant at = clock.instant();
                        transfer.markUnknown("capture_recovery", PendingAction.NONE, at);
                        orchestrator.persistTransfer(transfer);
                        trace.recordStateChange(
                            id,
                            "capture_recovery",
                            TransferState.IN_PROGRESS,
                            TransferState.UNKNOWN,
                            at);
                      }
                      return orchestrator.resolve(transfer);
                    })
                .orElseGet(() -> orchestrator.orchestrate(id, networkId, id, request, true)));
  }
}
