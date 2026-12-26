package io.github.mhnuk2007.finsim.transfer.internal;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
}
