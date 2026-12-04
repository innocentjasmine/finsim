package io.github.mhnuk2007.finsim.transfer;

import io.github.mhnuk2007.finsim.core.ApiErrorCode;

public final class TransferExceptions {

  private TransferExceptions() {}

  public static class TransferException extends RuntimeException {
    private final String code;

    public TransferException(String code, String message) {
      super(message);
      this.code = code;
    }

    public TransferException(ApiErrorCode code, String message) {
      this(code.code(), message);
    }

    public String code() {
      return code;
    }
  }

  public static class MissingIdempotencyKeyException extends TransferException {
    public MissingIdempotencyKeyException(String message) {
      super(ApiErrorCode.MISSING_IDEMPOTENCY_KEY, message);
    }
  }

  public static class IdempotencyConflictException extends TransferException {
    public IdempotencyConflictException(String message) {
      super(ApiErrorCode.IDEMPOTENCY_CONFLICT, message);
    }
  }

  public static class ReconciliationRequiredException extends TransferException {
    public ReconciliationRequiredException(String message) {
      super(ApiErrorCode.RECONCILIATION_REQUIRED, message);
    }
  }

  public static class TransferNotFoundException extends TransferException {
    public TransferNotFoundException(String id) {
      super(ApiErrorCode.NOT_FOUND, "Transfer not found: " + id);
    }
  }

  public static class InvalidTransferRequestException extends TransferException {
    public InvalidTransferRequestException(String message) {
      super(ApiErrorCode.INVALID_REQUEST, message);
    }
  }

  public static class TransferNotResolvableException extends TransferException {
    public TransferNotResolvableException(String message) {
      super(ApiErrorCode.TRANSFER_NOT_RESOLVABLE, message);
    }
  }

  public static class ConflictingDispenseOutcomeException extends TransferException {
    public ConflictingDispenseOutcomeException(String message) {
      super("ATM_CONFLICTING_OUTCOME", message);
    }
  }
}
