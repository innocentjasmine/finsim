package io.github.mhnuk2007.finsim.transfer.web;

import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationBusyException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SimulationRestoreFailedException;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.ErrorResponse;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ConflictingDispenseOutcomeException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.IdempotencyConflictException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.InvalidTransferRequestException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.MissingIdempotencyKeyException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.ReconciliationRequiredException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotFoundException;
import io.github.mhnuk2007.finsim.transfer.TransferExceptions.TransferNotResolvableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackageClasses = TransferController.class)
public class TransferExceptionHandler {

  @ExceptionHandler(
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<ErrorResponse> handleTypeMismatch(Exception ex) {
    return ResponseEntity.badRequest()
        .body(new ErrorResponse(ApiErrorCode.INVALID_REQUEST.code(), "Invalid query parameter."));
  }

  @ExceptionHandler(MissingIdempotencyKeyException.class)
  public ResponseEntity<ErrorResponse> handleMissingIdempotencyKey(
      MissingIdempotencyKeyException ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(InvalidTransferRequestException.class)
  public ResponseEntity<ErrorResponse> handleInvalidTransferRequest(
      InvalidTransferRequestException ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<ErrorResponse> handleIdempotencyConflict(IdempotencyConflictException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(ReconciliationRequiredException.class)
  public ResponseEntity<ErrorResponse> handleReconciliationRequired(
      ReconciliationRequiredException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(TransferNotResolvableException.class)
  public ResponseEntity<ErrorResponse> handleTransferNotResolvable(
      TransferNotResolvableException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(ConflictingDispenseOutcomeException.class)
  public ResponseEntity<ErrorResponse> handleConflictingDispenseOutcome(
      ConflictingDispenseOutcomeException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(TransferNotFoundException.class)
  public ResponseEntity<ErrorResponse> handleNotFound(TransferNotFoundException ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(io.github.mhnuk2007.finsim.registry.RegistryExceptions.NetworkNotFound.class)
  public ResponseEntity<ErrorResponse> handleNetworkNotFound(
      io.github.mhnuk2007.finsim.registry.RegistryExceptions.NetworkNotFound ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorResponse(ex.code(), ex.getMessage()));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorResponse(ApiErrorCode.INVALID_REQUEST.code(), ex.getMessage()));
  }

  @ExceptionHandler(SimulationBusyException.class)
  public ResponseEntity<ErrorResponse> handleSimulationBusy(SimulationBusyException ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorResponse(ApiErrorCode.SIMULATION_BUSY.code(), ex.getMessage()));
  }

  @ExceptionHandler(SimulationRestoreFailedException.class)
  public ResponseEntity<ErrorResponse> handleSimulationRestoreFailed(
      SimulationRestoreFailedException ex) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(new ErrorResponse(ApiErrorCode.SIMULATION_RESTORE_FAILED.code(), ex.getMessage()));
  }

  @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
  public ResponseEntity<ErrorResponse> handleHttpMessageNotReadable(
      org.springframework.http.converter.HttpMessageNotReadableException ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(
            new ErrorResponse(
                ApiErrorCode.INVALID_REQUEST.code(),
                "Malformed or unreadable JSON request payload."));
  }

  @ExceptionHandler({
    org.springframework.dao.OptimisticLockingFailureException.class,
    jakarta.persistence.OptimisticLockException.class
  })
  public ResponseEntity<ErrorResponse> handleOptimisticLockingFailure(Exception ex) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            new ErrorResponse(
                "IDEMPOTENCY_CONFLICT",
                "Concurrent state modification on transfer. Please retry the request."));
  }
}
