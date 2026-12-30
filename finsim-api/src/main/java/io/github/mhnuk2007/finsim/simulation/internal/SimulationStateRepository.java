package io.github.mhnuk2007.finsim.simulation.internal;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface SimulationStateRepository extends JpaRepository<SimulationStateEntity, Integer> {
  @Modifying
  @Query(
      value =
          """
          INSERT INTO simulation_interrupted_runs
            (target_run_id, source_run_id, boot_id, lifecycle_status, updated_at)
          SELECT active_run_id, source_run_id, boot_id, lifecycle_status, updated_at
            FROM simulation_state WHERE id = 1 AND lifecycle_status <> 'ACTIVE'
          """,
      nativeQuery = true)
  void archiveInterruptedRun();

  @Modifying
  @Query(
      value =
          """
          UPDATE simulation_state SET lifecycle_status = :outcome, updated_at = :now
           WHERE id = 1 AND boot_id = :bootId AND active_run_id = :target
             AND lifecycle_status = 'RESTORE_PENDING'
          """,
      nativeQuery = true)
  int finishPending(String bootId, String target, String outcome, Instant now);
}
