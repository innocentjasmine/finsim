package io.github.mhnuk2007.finsim.transfer.internal;

import io.github.mhnuk2007.finsim.core.TransferState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface TransferRepository extends JpaRepository<TransferEntity, String> {

  String FILTER =
      " FROM transfers WHERE simulation_run_id = :runId"
          + " AND (CAST(:network AS varchar) IS NULL OR network_id = :network)"
          + " AND (CAST(:state AS varchar) IS NULL OR state = :state)"
          + " AND (CAST(:institution AS varchar) IS NULL OR from_institution = :institution"
          + " OR to_institution = :institution)";

  @Query(
      value =
          "SELECT *" + FILTER + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
      nativeQuery = true)
  List<TransferEntity> listPage(
      @Param("runId") String runId,
      @Param("network") String network,
      @Param("state") String state,
      @Param("institution") String institution,
      @Param("limit") int limit,
      @Param("offset") int offset);

  @Query(value = "SELECT count(*)" + FILTER, nativeQuery = true)
  long countPage(
      @Param("runId") String runId,
      @Param("network") String network,
      @Param("state") String state,
      @Param("institution") String institution);

  Optional<TransferEntity> findBySimulationRunIdAndIdempotencyKey(
      String simulationRunId, String idempotencyKey);

  @Query(
      value =
          "SELECT count(*) FROM transfers WHERE simulation_run_id = :runId"
              + " AND state NOT IN ('COMPLETED', 'REJECTED')",
      nativeQuery = true)
  long countUnresolvedByRunId(@Param("runId") String runId);

  @Query(
      value =
          """
          SELECT version FROM transfers
          WHERE simulation_run_id = :run AND id = :id AND settles_authorization_hold
          FOR UPDATE
          """,
      nativeQuery = true)
  Optional<Long> lockCaptureVersion(@Param("run") String run, @Param("id") String id);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      "UPDATE TransferEntity t SET t.state = :unknown, t.updatedAt = :now, t.version = t.version + 1"
          + " WHERE t.id = :id AND t.state = :inProgress AND t.updatedAt <= :staleBefore"
          + " AND t.version = :expectedVersion")
  int claimStaleInProgress(
      @Param("id") String id,
      @Param("inProgress") TransferState inProgress,
      @Param("unknown") TransferState unknown,
      @Param("staleBefore") Instant staleBefore,
      @Param("expectedVersion") Long expectedVersion,
      @Param("now") Instant now);
}
