package io.github.mhnuk2007.finsim.authorization.internal;

import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.Authorization;
import io.github.mhnuk2007.finsim.core.AuthorizationState;
import io.github.mhnuk2007.finsim.core.Money;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AuthorizationRepository {
  public record Capture(
      String runId,
      String authorizationId,
      String transferId,
      String key,
      BigDecimal amount,
      boolean finalCapture,
      String outcome,
      Instant createdAt) {}

  public record Event(String fingerprint, String response) {}

  private final JdbcTemplate jdbc;

  public AuthorizationRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void lock(String resource) {
    jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 204))", rs -> {}, resource);
  }

  public Optional<Authorization> find(String runId, String id, boolean lock) {
    return jdbc
        .query(
            "SELECT * FROM authorizations WHERE simulation_run_id = ? AND id = ?"
                + (lock ? " FOR UPDATE" : ""),
            (rs, row) -> authorization(rs),
            runId,
            id)
        .stream()
        .findFirst();
  }

  public List<Authorization> open(String runId) {
    return jdbc.query(
        """
        SELECT * FROM authorizations WHERE simulation_run_id = ?
        AND state IN ('AUTHORIZED', 'PARTIALLY_CAPTURED') ORDER BY created_at, id
        """,
        (rs, row) -> authorization(rs),
        runId);
  }

  public void insert(String runId, Authorization auth, Instant at) {
    jdbc.update(
        """
        INSERT INTO authorizations (simulation_run_id, id, network_id, from_institution,
          from_account, to_institution, to_account, currency, authorized_amount,
          captured_amount, voided_amount, state, expires_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        runId,
        auth.id(),
        auth.networkId(),
        auth.from().institutionId(),
        auth.from().accountReference(),
        auth.to().institutionId(),
        auth.to().accountReference(),
        auth.money().currency(),
        auth.money().amount(),
        auth.capturedAmount(),
        auth.voidedAmount(),
        auth.state().name(),
        timestamp(auth.expiresAt()),
        timestamp(at),
        timestamp(at));
  }

  public void update(String runId, Authorization auth, Instant at) {
    jdbc.update(
        """
        UPDATE authorizations SET captured_amount = ?, voided_amount = ?, state = ?, updated_at = ?
        WHERE simulation_run_id = ? AND id = ?
        """,
        auth.capturedAmount(),
        auth.voidedAmount(),
        auth.state().name(),
        timestamp(at),
        runId,
        auth.id());
  }

  public void markExpiryDue(String runId, String id) {
    jdbc.update(
        "UPDATE authorizations SET expiry_due = TRUE WHERE simulation_run_id = ? AND id = ?",
        runId,
        id);
  }

  public boolean expiryDue(String runId, String id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT expiry_due FROM authorizations WHERE simulation_run_id = ? AND id = ?",
            Boolean.class,
            runId,
            id));
  }

  public Optional<Event> event(String runId, String scope, String key) {
    return jdbc
        .query(
            """
        SELECT fingerprint, response FROM authorization_events
        WHERE simulation_run_id = ? AND key_scope = ? AND idempotency_key = ?
        """,
            (rs, row) -> new Event(rs.getString(1), rs.getString(2)),
            runId,
            scope,
            key)
        .stream()
        .findFirst();
  }

  public void event(
      String runId,
      String id,
      String operation,
      String scope,
      String key,
      String fingerprint,
      String response,
      Instant at,
      Instant virtualAt) {
    jdbc.update(
        """
        INSERT INTO authorization_events (simulation_run_id, authorization_id, operation, key_scope,
          idempotency_key, fingerprint, response, created_at, virtual_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        runId,
        id,
        operation,
        scope,
        key,
        fingerprint,
        response,
        timestamp(at),
        timestamp(virtualAt));
  }

  public void recordResponse(String runId, String scope, String key, String response) {
    jdbc.update(
        """
        UPDATE authorization_events SET response = ?
        WHERE simulation_run_id = ? AND key_scope = ? AND idempotency_key = ? AND response IS NULL
        """,
        response,
        runId,
        scope,
        key);
  }

  public void insertCapture(Capture capture) {
    jdbc.update(
        """
        INSERT INTO authorization_captures (simulation_run_id, authorization_id, transfer_id,
          idempotency_key, amount, final_capture, outcome, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        capture.runId(),
        capture.authorizationId(),
        capture.transferId(),
        capture.key(),
        capture.amount(),
        capture.finalCapture(),
        capture.outcome(),
        timestamp(capture.createdAt()));
  }

  public Optional<Capture> capture(String transferId) {
    return jdbc
        .query(
            "SELECT * FROM authorization_captures WHERE transfer_id = ? AND idempotency_key IS NOT NULL",
            (rs, row) -> captureRow(rs),
            transferId)
        .stream()
        .findFirst();
  }

  public Optional<Capture> attempt(String runId, String id, String key) {
    return jdbc
        .query(
            """
        SELECT * FROM authorization_captures
        WHERE simulation_run_id = ? AND authorization_id = ? AND idempotency_key = ?
        """,
            (rs, row) -> captureRow(rs),
            runId,
            id,
            key)
        .stream()
        .findFirst();
  }

  public Optional<Capture> unsettled(String runId, String id) {
    return jdbc
        .query(
            """
        SELECT * FROM authorization_captures WHERE simulation_run_id = ? AND authorization_id = ?
        AND outcome IN ('PENDING', 'UNKNOWN')
        """,
            (rs, row) -> captureRow(rs),
            runId,
            id)
        .stream()
        .findFirst();
  }

  public boolean hasUnsettled(String runId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
        SELECT EXISTS (SELECT 1 FROM authorization_captures WHERE simulation_run_id = ?
        AND outcome IN ('PENDING', 'UNKNOWN'))
        """,
            Boolean.class,
            runId));
  }

  public List<Capture> settled(String runId, String id) {
    return jdbc.query(
        """
        SELECT * FROM authorization_captures WHERE simulation_run_id = ? AND authorization_id = ?
        AND outcome = 'COMPLETED' ORDER BY created_at, transfer_id
        """,
        (rs, row) -> captureRow(rs),
        runId,
        id);
  }

  // Only a successor simulation boot can reclaim abandoned attempts (ADR 0005).
  // A delayed worker must never lose ownership just because a timeout elapsed.
  public boolean claim(Capture attempt, UUID owner, String bootId) {
    return jdbc.update(
            """
            UPDATE authorization_captures SET settlement_owner = ?, settlement_boot = ?
            WHERE simulation_run_id = ? AND transfer_id = ? AND outcome = ?
              AND (settlement_owner IS NULL OR settlement_boot <> ?)
              AND EXISTS (SELECT 1 FROM simulation_state WHERE id = 1 AND boot_id = ?)
            """,
            owner,
            bootId,
            attempt.runId(),
            attempt.transferId(),
            attempt.outcome(),
            bootId,
            bootId)
        == 1;
  }

  public boolean finish(Capture attempt, UUID owner, String outcome) {
    return jdbc.update(
            """
            UPDATE authorization_captures
            SET outcome = ?, settlement_owner = NULL, settlement_boot = NULL
            WHERE simulation_run_id = ? AND transfer_id = ?
              AND outcome = ? AND settlement_owner = ?
              AND settlement_boot = (SELECT boot_id FROM simulation_state WHERE id = 1)
            """,
            outcome,
            attempt.runId(),
            attempt.transferId(),
            attempt.outcome(),
            owner)
        == 1;
  }

  public void release(Capture attempt, UUID owner) {
    jdbc.update(
        """
        UPDATE authorization_captures SET settlement_owner = NULL, settlement_boot = NULL
        WHERE simulation_run_id = ? AND transfer_id = ? AND settlement_owner = ?
        """,
        attempt.runId(),
        attempt.transferId(),
        owner);
  }

  private static Authorization authorization(ResultSet rs) throws SQLException {
    return new Authorization(
        rs.getString("id"),
        rs.getString("network_id"),
        AccountRef.of(rs.getString("from_institution"), rs.getString("from_account")),
        AccountRef.of(rs.getString("to_institution"), rs.getString("to_account")),
        new Money(rs.getBigDecimal("authorized_amount"), rs.getString("currency")),
        rs.getBigDecimal("captured_amount"),
        rs.getBigDecimal("voided_amount"),
        AuthorizationState.valueOf(rs.getString("state")),
        rs.getTimestamp("expires_at").toInstant());
  }

  private static Capture captureRow(ResultSet rs) throws SQLException {
    return new Capture(
        rs.getString("simulation_run_id"),
        rs.getString("authorization_id"),
        rs.getString("transfer_id"),
        rs.getString("idempotency_key"),
        rs.getBigDecimal("amount"),
        rs.getBoolean("final_capture"),
        rs.getString("outcome"),
        rs.getTimestamp("created_at").toInstant());
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.from(instant);
  }
}
