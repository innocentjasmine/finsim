package io.github.mhnuk2007.finsim.simulation.web;

import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationBusyException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIncompatibleException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotNotFoundException;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationErrorResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.InvalidSimulationRequestException;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.SimulationControlDisabledException;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.SnapshotReconciliationRequiredException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(
    basePackageClasses = {VirtualClockController.class, SimulationController.class})
public class SimulationExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(SimulationExceptionHandler.class);

  @ExceptionHandler(SimulationControlDisabledException.class)
  public ResponseEntity<SimulationErrorResponse> handleControlDisabled(
      SimulationControlDisabledException ex) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new SimulationErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler({InvalidSimulationRequestException.class, IllegalArgumentException.class})
  public ResponseEntity<SimulationErrorResponse> handleBadRequest(Exception ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new SimulationErrorResponse(ApiErrorCode.INVALID_REQUEST.code(), ex.getMessage()));
  }

  @ExceptionHandler(SnapshotNotFoundException.class)
  public ResponseEntity<SimulationErrorResponse> handleSnapshotNotFound(
      SnapshotNotFoundException ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new SimulationErrorResponse(ApiErrorCode.SNAPSHOT_NOT_FOUND.code(), ex.getMessage()));
  }

  @ExceptionHandler(SnapshotIncompatibleException.class)
  public ResponseEntity<SimulationErrorResponse> handleSnapshotIncompatible(
      SnapshotIncompatibleException ex) {
    return ResponseEntity.status(422)
        .body(
            new SimulationErrorResponse(
                ApiErrorCode.SNAPSHOT_INCOMPATIBLE.code(), ex.getMessage()));
  }

  @ExceptionHandler(SnapshotIntegrityException.class)
  public ResponseEntity<SimulationErrorResponse> handleSnapshotIntegrity(
      SnapshotIntegrityException ex) {
    return ResponseEntity.status(422)
        .body(
            new SimulationErrorResponse(
                ApiErrorCode.SNAPSHOT_INTEGRITY_FAILED.code(), ex.getMessage()));
  }

  @ExceptionHandler(SnapshotReconciliationRequiredException.class)
  public ResponseEntity<SimulationErrorResponse> handlePendingCapture(
      SnapshotReconciliationRequiredException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new SimulationErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(SimulationBusyException.class)
  public ResponseEntity<SimulationErrorResponse> handleSimulationBusy(SimulationBusyException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new SimulationErrorResponse(ApiErrorCode.SIMULATION_BUSY.code(), ex.getMessage()));
  }

  @ExceptionHandler(SimulationRestoreFailedException.class)
  public ResponseEntity<SimulationErrorResponse> handleRestoreFailed(
      SimulationRestoreFailedException ex) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(
            new SimulationErrorResponse(
                ApiErrorCode.SIMULATION_RESTORE_FAILED.code(), ex.getMessage()));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<SimulationErrorResponse> handleUnreadableJson(
      HttpMessageNotReadableException ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(
            new SimulationErrorResponse(
                ApiErrorCode.INVALID_REQUEST.code(),
                "Malformed or unreadable JSON request payload."));
  }

  /**
   * A lifecycle step that failed before its commit was rolled back: the active run is unchanged.
   */
  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<SimulationErrorResponse> handleUnexpected(RuntimeException ex) {
    log.error("Simulation control request failed", ex);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(
            new SimulationErrorResponse(
                ApiErrorCode.INTERNAL_ERROR.code(),
                "The request failed unexpectedly. See the server log for the cause."));
  }
}
