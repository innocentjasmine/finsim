package io.github.mhnuk2007.finsim.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * API-level error codes used in HTTP responses (e.g. 400 Bad Request, 404 Not Found, 409 Conflict).
 *
 * <p>These are distinct from {@link ReasonCode}, which represent domain rejection reasons for a
 * financial transfer. Every constant's code equals its name, and no code may equal a {@link
 * ReasonCode} that FinSim itself emits (see {@code Transfer.reject}).
 *
 * <p>{@code CAPABILITY_NOT_SUPPORTED} is returned by the registry as an HTTP 422 code but is
 * deliberately not listed here: it is also a FinSim-emitted {@link ReasonCode}, and {@code
 * Transfer.reject} refuses FINSIM-emitted reason codes that match an {@code ApiErrorCode}.
 */
public enum ApiErrorCode {
  INVALID_REQUEST("INVALID_REQUEST", "Invalid, malformed, or missing request fields"),
  MISSING_IDEMPOTENCY_KEY(
      "MISSING_IDEMPOTENCY_KEY",
      "The Idempotency-Key header is missing or not between 8 and 128 characters"),
  IDEMPOTENCY_CONFLICT(
      "IDEMPOTENCY_CONFLICT", "The Idempotency-Key was used with a different request body"),
  RECONCILIATION_REQUIRED(
      "RECONCILIATION_REQUIRED", "Transfer is in UNKNOWN state and must be resolved before retry"),
  TRANSFER_NOT_RESOLVABLE(
      "TRANSFER_NOT_RESOLVABLE", "Only transfers in UNKNOWN state can be resolved"),
  NOT_FOUND("NOT_FOUND", "The requested resource was not found"),
  ACCOUNT_NOT_FOUND(
      "ACCOUNT_NOT_FOUND",
      "The requested account or currency balance does not exist at the participant"),
  NETWORK_ALREADY_EXISTS(
      "NETWORK_ALREADY_EXISTS",
      "A network with this id already exists with a different definition"),
  NETWORK_NOT_FOUND("NETWORK_NOT_FOUND", "The requested network does not exist"),
  INVALID_INSTITUTION("INVALID_INSTITUTION", "The institution definition is invalid"),
  INSTITUTION_NOT_FOUND("INSTITUTION_NOT_FOUND", "The requested institution does not exist"),
  INSTITUTION_ALREADY_EXISTS(
      "INSTITUTION_ALREADY_EXISTS",
      "An institution with this id already exists with a different definition"),
  NOT_A_MEMBER("NOT_A_MEMBER", "The institution is not a member of the network"),
  INSTITUTION_SUSPENDED(
      "INSTITUTION_SUSPENDED", "The institution is suspended and cannot process transactions"),
  SIMULATION_CONTROL_DISABLED(
      "SIMULATION_CONTROL_DISABLED",
      "Simulation-control mutation endpoint is disabled in this environment"),
  SIMULATION_BUSY(
      "SIMULATION_BUSY", "Simulation lifecycle transition is in progress; retry once active"),
  SNAPSHOT_NOT_FOUND("SNAPSHOT_NOT_FOUND", "The requested simulation snapshot does not exist"),
  SNAPSHOT_INCOMPATIBLE(
      "SNAPSHOT_INCOMPATIBLE", "Snapshot cannot be restored in this runtime or JVM boot"),
  SNAPSHOT_INTEGRITY_FAILED(
      "SNAPSHOT_INTEGRITY_FAILED", "Snapshot checksum or payload integrity validation failed"),
  SIMULATION_RESTORE_FAILED(
      "SIMULATION_RESTORE_FAILED",
      "Simulation restore failed after persistence commit; reset required"),
  INTERNAL_ERROR(
      "INTERNAL_ERROR", "The request failed unexpectedly; see the server log for the cause"),
  AUTHORIZATION_ALREADY_TERMINAL(
      "AUTHORIZATION_ALREADY_TERMINAL", "The authorization is already terminal"),
  AUTHORIZATION_EXPIRED("AUTHORIZATION_EXPIRED", "The authorization has expired"),
  OVER_CAPTURE_NOT_ALLOWED("OVER_CAPTURE_NOT_ALLOWED", "The capture exceeds the remaining hold"),
  INSUFFICIENT_AVAILABLE_BALANCE(
      "INSUFFICIENT_AVAILABLE_BALANCE", "The account cannot fund the requested hold"),
  ADMIN_DISABLED(
      "ADMIN_DISABLED",
      "Administrative endpoints are disabled on this deployment and no valid admin token was sent");

  private static final Map<String, ApiErrorCode> BY_CODE =
      Collections.unmodifiableMap(
          Arrays.stream(values())
              .collect(Collectors.toMap(ApiErrorCode::code, Function.identity())));

  private final String code;
  private final String description;

  ApiErrorCode(String code, String description) {
    this.code = code;
    this.description = description;
  }

  public String code() {
    return code;
  }

  public String description() {
    return description;
  }

  public static Optional<ApiErrorCode> find(String code) {
    if (code == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(BY_CODE.get(code));
  }
}
