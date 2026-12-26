package io.github.mhnuk2007.finsim.transfer.internal;

import io.github.mhnuk2007.finsim.core.StageEntry;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dedicated transactional helper bean for persisting transfer state and stage transitions.
 *
 * <p>Separating persistence onto this independent Spring bean ensures that invocations from {@link
 * TransferOrchestrator} pass through Spring's AOP transaction proxy, eliminating internal
 * self-invocation proxy bypass.
 */
@Component
public class TransferPersistenceHelper {

  private final TransferRepository transferRepository;
  private final TransferStageRepository stageRepository;
  private final SimulationRunContext runContext;
  private final AtmWithdrawalRepository withdrawalRepository;

  @Autowired
  public TransferPersistenceHelper(
      TransferRepository transferRepository,
      TransferStageRepository stageRepository,
      SimulationRunContext runContext,
      AtmWithdrawalRepository withdrawalRepository) {
    this.transferRepository = transferRepository;
    this.stageRepository = stageRepository;
    this.runContext = runContext;
    this.withdrawalRepository = withdrawalRepository;
  }

  public TransferPersistenceHelper(
      TransferRepository transferRepository, TransferStageRepository stageRepository) {
    this(transferRepository, stageRepository, null, null);
  }

  // Publish the run/key and its operation together, before any participant calls.
  @Transactional
  public void persistWithdrawal(Transfer transfer, AtmWithdrawalEntity withdrawal) {
    saveTransfer(transfer);
    withdrawalRepository.save(withdrawal);
  }

  @Transactional
  public void persistTransfer(Transfer transfer) {
    saveTransfer(transfer);
  }

  private void saveTransfer(Transfer transfer) {
    Optional<TransferEntity> existingOpt = transferRepository.findById(transfer.getId());
    TransferEntity entity;
    boolean shouldIncrementVersion = false;
    if (existingOpt.isPresent()) {
      TransferEntity existing = existingOpt.get();
      if (existing.getVersion() != null && !existing.getVersion().equals(transfer.getVersion())) {
        throw new ObjectOptimisticLockingFailureException(TransferEntity.class, transfer.getId());
      }
      boolean changed = existing.updateFrom(transfer);
      shouldIncrementVersion = existing.getVersion() != null && changed;
      entity = existing;
    } else {
      entity = TransferEntity.from(SimulationRunContext.resolveRunId(runContext), transfer);
    }

    if (transfer.settlesAuthorizationHold()) {
      // Capture and its reversal can persist several transitions inside one settlement transaction.
      transferRepository.saveAndFlush(entity);
    } else {
      transferRepository.save(entity);
    }
    if (shouldIncrementVersion) {
      transfer.incrementVersion();
    }

    // Save any newly appended stages
    long existingCount = stageRepository.findByTransferIdOrderByIdAsc(transfer.getId()).size();
    if (transfer.getStageHistory().size() > existingCount) {
      for (int i = (int) existingCount; i < transfer.getStageHistory().size(); i++) {
        StageEntry entry = transfer.getStageHistory().get(i);
        TransferStageEntity stageEntity =
            TransferStageEntity.of(
                transfer.getId(),
                entry.stage(),
                entry.outcome().name(),
                entry.details(),
                entry.at());
        stageRepository.save(stageEntity);
      }
    }
  }
}
