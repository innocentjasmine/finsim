package io.github.mhnuk2007.finsim.ledger.internal;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AccountRepository extends JpaRepository<AccountEntity, String> {

  @Modifying(flushAutomatically = true)
  @Query(
      value =
          "INSERT INTO accounts (id, simulation_run_id, institution_id, account_reference,"
              + " currency, settled_balance, reserved_balance, provenance, version, created_at,"
              + " updated_at) VALUES (:id, :runId, :institutionId, :accountRef, :currency,"
              + " 0.00000000, 0.00000000, 'SYNTHETIC', 0, :now, :now) ON CONFLICT"
              + " (simulation_run_id, institution_id, account_reference, currency) DO NOTHING",
      nativeQuery = true)
  int insertIfAbsent(
      @Param("id") String id,
      @Param("runId") String runId,
      @Param("institutionId") String institutionId,
      @Param("accountRef") String accountRef,
      @Param("currency") String currency,
      @Param("now") Instant now);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "SELECT a FROM AccountEntity a "
          + "WHERE a.simulationRunId = :runId "
          + "AND a.institutionId = :institutionId "
          + "AND a.accountReference = :accountRef "
          + "AND a.currency = :currency")
  Optional<AccountEntity> findForUpdate(
      @Param("runId") String runId,
      @Param("institutionId") String institutionId,
      @Param("accountRef") String accountRef,
      @Param("currency") String currency);

  Optional<AccountEntity> findBySimulationRunIdAndInstitutionIdAndAccountReferenceAndCurrency(
      String simulationRunId, String institutionId, String accountReference, String currency);

  List<AccountEntity> findBySimulationRunIdOrderByInstitutionIdAscAccountReferenceAscCurrencyAsc(
      String simulationRunId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "SELECT a FROM AccountEntity a WHERE a.simulationRunId = :runId "
          + "ORDER BY a.institutionId ASC, a.accountReference ASC, a.currency ASC")
  List<AccountEntity> findAllForUpdateBySimulationRunId(@Param("runId") String runId);
}
