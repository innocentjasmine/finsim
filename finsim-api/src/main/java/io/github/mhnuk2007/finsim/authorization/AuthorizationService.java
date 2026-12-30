package io.github.mhnuk2007.finsim.authorization;

import static io.github.mhnuk2007.finsim.core.ApiErrorCode.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizationResponse;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizeRequest;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.AuthorizeResult;
import io.github.mhnuk2007.finsim.authorization.AuthorizationDtos.CaptureRequest;
import io.github.mhnuk2007.finsim.authorization.internal.AuthorizationRepository;
import io.github.mhnuk2007.finsim.authorization.internal.AuthorizationRepository.Capture;
import io.github.mhnuk2007.finsim.authorization.internal.AuthorizationRepository.Event;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import io.github.mhnuk2007.finsim.core.Authorization;
import io.github.mhnuk2007.finsim.core.AuthorizationState;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.Transfer;
import io.github.mhnuk2007.finsim.core.TransferState;
import io.github.mhnuk2007.finsim.ledger.LedgerExceptions.InsufficientAvailableBalanceException;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.registry.Capability;
import io.github.mhnuk2007.finsim.registry.Registry;
import io.github.mhnuk2007.finsim.registry.RegistryException;
import io.github.mhnuk2007.finsim.sim.ScheduledEventHandle;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.simulation.SimulationRunContext;
import io.github.mhnuk2007.finsim.transfer.AuthorizationCaptureResolution;
import io.github.mhnuk2007.finsim.transfer.AuthorizationCaptureTransfers;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.AccountRefDto;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.CreateTransferRequest;
import io.github.mhnuk2007.finsim.transfer.TransferDtos.MoneyDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthorizationService implements AuthorizationCaptureResolution {
  static final String EXPIRY_EVENT_PREFIX = "authorization-expiry:";
  private static final Duration DEFAULT_TTL = Duration.ofDays(7);
  private static final String CREATE_SCOPE = "";

  private record ExpiryKey(String runId, String id) {}

  private record CaptureStart(Capture capture, AuthorizationResponse replay) {}

  private record Settlement(Transfer transfer, AuthorizationResponse response) {}

  private final ConcurrentMap<String, CompletableFuture<Void>> inFlight = new ConcurrentHashMap<>();
  private final String bootId;
  private final AuthorizationRepository repository;
  private final LedgerService ledger;
  private final Registry registry;
  private final VirtualClock virtualClock;
  private final Clock wallClock;
  private final SimulationRunContext runContext;
  private final AuthorizationCaptureTransfers transfers;
  private final ObjectMapper json = JsonMapper.builder().findAndAddModules().build();
  private final TransactionTemplate transactions;
  private final ConcurrentMap<ExpiryKey, ScheduledEventHandle> expiryHandles =
      new ConcurrentHashMap<>();

  public AuthorizationService(
      AuthorizationRepository repository,
      LedgerService ledger,
      Registry registry,
      VirtualClock virtualClock,
      Clock wallClock,
      SimulationRunContext runContext,
      AuthorizationCaptureTransfers transfers,
      SimulationCoordinator coordinator,
      PlatformTransactionManager manager) {
    this.bootId = coordinator.bootId();
    this.repository = repository;
    this.ledger = ledger;
    this.registry = registry;
    this.virtualClock = virtualClock;
    this.wallClock = wallClock;
    this.runContext = runContext;
    this.transfers = transfers;
    this.transactions = new TransactionTemplate(manager);
  }

  public AuthorizeResult authorize(String key, AuthorizeRequest request) {
    requireKey(key);
    if (request == null || request.money() == null) {
      throw error(400, INVALID_REQUEST, "An authorization request and money are required");
    }
    String network = identifier(request.networkId(), "networkId");
    AccountRef from = account(request.from());
    AccountRef to = account(request.to());
    if (from.equals(to)) {
      throw error(400, INVALID_REQUEST, "The cardholder and merchant accounts must differ");
    }
    String currency = request.money().currency();
    if (currency == null || !currency.matches("[A-Z]{3}")) {
      throw error(400, INVALID_REQUEST, "Currency must be three uppercase letters");
    }
    Money money = new Money(amount(request.money().amount()), currency);
    Duration ttl = ttl(request);
    String fingerprint =
        fingerprint("AUTHORIZE", network, from, to, money, ttl, request.expiresAt());

    try (var permit = SimulationRunContext.acquirePermitOrDefault(runContext)) {
      String runId = permit.simulationRunId();
      Instant now = virtualClock.now();
      AuthorizeResult result;
      try {
        result =
            transactions.execute(
                status -> {
                  repository.lock("authorize:" + runId + ":" + key);
                  Event existing = event(runId, CREATE_SCOPE, key, fingerprint);
                  if (existing != null) {
                    return new AuthorizeResult(readResponse(existing.response()), true);
                  }
                  Instant expiry = expiration(request, ttl, now);
                  validateRouting(network, from, to, money.currency());
                  Authorization auth =
                      Authorization.open(
                          UUID.randomUUID().toString(), network, from, to, money, expiry);
                  ledger.placeHold(runId, from, money);
                  repository.insert(runId, auth, wallClock.instant());
                  AuthorizationResponse body = response(runId, auth, null);
                  recordEvent(
                      runId, auth.id(), "AUTHORIZE", CREATE_SCOPE, key, fingerprint, body, now);
                  return new AuthorizeResult(body, false);
                });
      } catch (InsufficientAvailableBalanceException ex) {
        throw error(422, INSUFFICIENT_AVAILABLE_BALANCE, ex.getMessage());
      }
      if (!result.replay()) {
        schedule(
            runId, result.authorization().authorizationId(), result.authorization().expiresAt());
      }
      return result;
    }
  }

  public AuthorizationResponse get(String id) {
    String runId = SimulationRunContext.resolveRunId(runContext);
    return transactions.execute(
        status -> response(runId, requireAuthorization(runId, id, true), null));
  }

  public AuthorizationResponse capture(String id, String key, CaptureRequest request) {
    requireKey(key);
    BigDecimal requested =
        request != null && request.amount() != null ? amount(request.amount()) : null;
    boolean finalCapture = request != null && request.finalCapture();
    String fingerprint = fingerprint("CAPTURE", requested, finalCapture);
    try (var permit = SimulationRunContext.acquirePermitOrDefault(runContext)) {
      String runId = permit.simulationRunId();
      Instant now = virtualClock.now();
      CaptureStart start =
          transactions.execute(
              status -> {
                Authorization auth = requireAuthorization(runId, id, true);
                Event existing = event(runId, id, key, fingerprint);
                if (existing != null) {
                  if (existing.response() != null) {
                    return new CaptureStart(null, readResponse(existing.response()));
                  }
                  return new CaptureStart(repository.attempt(runId, id, key).orElseThrow(), null);
                }
                requireNoUnsettled(runId, id);
                if (!usable(runId, auth, now)) {
                  return null;
                }
                BigDecimal value = requested == null ? auth.remainingHold() : requested;
                if (value.compareTo(auth.remainingHold()) > 0) {
                  throw error(422, OVER_CAPTURE_NOT_ALLOWED, "Capture exceeds the remaining hold");
                }
                Capture attempt =
                    new Capture(
                        runId,
                        id,
                        "tx-" + UUID.randomUUID(),
                        key,
                        value,
                        finalCapture,
                        "PENDING",
                        wallClock.instant());
                repository.insertCapture(attempt);
                recordEvent(runId, id, "CAPTURE", id, key, fingerprint, null, now);
                return new CaptureStart(attempt, null);
              });
      if (start == null) {
        cancel(runId, id);
        throw expired();
      }
      if (start.replay() != null) {
        return start.replay();
      }
      return settle(start.capture(), false).response();
    }
  }

  public AuthorizationResponse voidAuthorization(String id, String key) {
    requireKey(key);
    String fingerprint = fingerprint("VOID");
    try (var permit = SimulationRunContext.acquirePermitOrDefault(runContext)) {
      String runId = permit.simulationRunId();
      Instant now = virtualClock.now();
      AuthorizationResponse result =
          transactions.execute(
              status -> {
                Authorization auth = requireAuthorization(runId, id, true);
                Event existing = event(runId, id, key, fingerprint);
                if (existing != null) {
                  return readResponse(existing.response());
                }
                requireNoUnsettled(runId, id);
                if (!usable(runId, auth, now)) {
                  return null;
                }
                Authorization closed = release(runId, auth, AuthorizationState.VOIDED);
                AuthorizationResponse body = response(runId, closed, null);
                recordEvent(runId, id, "VOID", id, key, fingerprint, body, now);
                return body;
              });
      cancel(runId, id);
      if (result == null) {
        throw expired();
      }
      return result;
    }
  }

  @Override
  public Optional<Transfer> resolveCapture(String transactionId) {
    return repository
        .capture(transactionId)
        .map(
            capture ->
                SimulationRunContext.executeWithRunIdOrDefault(
                    runContext, capture.runId(), () -> settle(capture, true).transfer()));
  }

  private Settlement settle(Capture original, boolean resolving) {
    // Coalesce local contenders outside the pool. Only the database claim grants ownership.
    var done = new CompletableFuture<Void>();
    CompletableFuture<Void> prior;
    while ((prior = inFlight.putIfAbsent(original.transferId(), done)) != null) {
      prior.join();
    }
    try {
      return settleExclusively(original, resolving);
    } finally {
      inFlight.remove(original.transferId(), done);
      done.complete(null);
    }
  }

  private Settlement settleExclusively(Capture original, boolean resolving) {
    String runId = original.runId();
    String id = original.authorizationId();
    UUID owner = UUID.randomUUID();
    Capture attempt =
        transactions.execute(
            status -> {
              Capture current = repository.capture(original.transferId()).orElseThrow();
              if (isDefinitive(current.outcome())
                  || (!resolving && current.outcome().equals("UNKNOWN"))) {
                return null;
              }
              if (!repository.claim(current, owner, bootId)) throw busy(current);
              return current;
            });
    if (attempt == null) {
      if (resolving) return new Settlement(transfers.get(original.transferId()), null);
      return new Settlement(
          null, readResponse(repository.event(runId, id, original.key()).orElseThrow().response()));
    }

    Settlement result;
    try {
      Authorization auth = requireAuthorization(runId, id, false);
      Instant now = virtualClock.now();
      Transfer transfer =
          transfers.settle(
              attempt.transferId(),
              auth.networkId(),
              new CreateTransferRequest(
                  dto(auth.from()),
                  dto(auth.to()),
                  new MoneyDto(attempt.amount().toPlainString(), auth.money().currency()),
                  id),
              now);
      // Never acquire the virtual clock lock while holding a database row (ADR 0004).
      Instant afterIo = virtualClock.now();
      result = transactions.execute(status -> finish(attempt, owner, auth, transfer, now, afterIo));
    } catch (RuntimeException | Error failure) {
      // A failed final transaction leaves the original attempt and transfer evidence recoverable.
      try {
        repository.release(attempt, owner);
      } catch (RuntimeException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
    if (expire(runId, id, virtualClock.now())) cancel(runId, id);
    return result;
  }

  private Settlement finish(
      Capture attempt,
      UUID owner,
      Authorization before,
      Transfer transfer,
      Instant now,
      Instant afterIo) {
    String runId = attempt.runId();
    String id = attempt.authorizationId();
    Authorization auth = requireAuthorization(runId, id, true);
    // Compare the owner generation and the authorization snapshot under lock. The expiry_due
    // flag can legitimately change while the participant is processing.
    if (!auth.equals(before)
        || !transfers.lockVersion(runId, transfer)
        || !repository.finish(attempt, owner, transfer.getState().name())) {
      throw busy(attempt);
    }
    if (transfer.getState() == TransferState.COMPLETED) {
      Authorization captured = auth.capture(attempt.amount(), attempt.finalCapture());
      ledger.captureHold(
          runId,
          auth.from(),
          auth.to(),
          new Money(attempt.amount(), auth.money().currency()),
          new Money(captured.voidedAmount(), auth.money().currency()),
          attempt.transferId(),
          attempt.transferId() + ":hold-capture",
          now,
          "Card authorization capture " + id);
      auth = captured;
      repository.update(runId, auth, wallClock.instant());
    }
    recordEvent(runId, id, transfer.getState().name(), null, null, null, null, now);
    if (transfer.getState().isTerminal()
        && auth.state().isOpen()
        && (!afterIo.isBefore(auth.expiresAt()) || repository.expiryDue(runId, id))) {
      auth =
          expireLocked(
              runId, auth, afterIo.isBefore(auth.expiresAt()) ? auth.expiresAt() : afterIo);
    }
    AuthorizationResponse body = response(runId, auth, transfer);
    repository.recordResponse(runId, id, attempt.key(), writeJson(body));
    return new Settlement(transfer, body);
  }

  private static AuthorizationException busy(Capture attempt) {
    return new AuthorizationException(
        409,
        RECONCILIATION_REQUIRED.code(),
        "Capture ownership changed. Resolve transfer " + attempt.transferId(),
        attempt.transferId());
  }

  private static boolean isDefinitive(String outcome) {
    return "COMPLETED".equals(outcome) || "REJECTED".equals(outcome);
  }

  void schedule(String runId, String id, Instant expiresAt) {
    if (!virtualClock.now().isBefore(expiresAt)) {
      expire(runId, id, virtualClock.now());
      return;
    }
    ExpiryKey key = new ExpiryKey(runId, id);
    ScheduledEventHandle handle;
    try {
      handle =
          virtualClock.schedule(
              expiresAt,
              0,
              EXPIRY_EVENT_PREFIX + id,
              () -> {
                expiryHandles.remove(key);
                if (runId.equals(SimulationRunContext.resolveRunId(runContext))) {
                  expire(runId, id, virtualClock.now());
                }
              });
    } catch (IllegalArgumentException ex) {
      Instant current = virtualClock.now();
      if (current.isBefore(expiresAt)) {
        throw ex;
      }
      expire(runId, id, current);
      return;
    }
    expiryHandles.put(key, handle);
    if (!repository.find(runId, id, false).orElseThrow().state().isOpen()
        || !virtualClock.now().isBefore(expiresAt)) {
      cancel(runId, id);
      expire(runId, id, virtualClock.now());
    }
  }

  void clearExpiryHandles() {
    expiryHandles.clear();
  }

  private void cancel(String runId, String id) {
    ScheduledEventHandle handle = expiryHandles.remove(new ExpiryKey(runId, id));
    if (handle != null) {
      virtualClock.cancel(handle);
    }
  }

  private boolean expire(String runId, String id, Instant now) {
    return Boolean.TRUE.equals(
        transactions.execute(
            status -> {
              Authorization auth = requireAuthorization(runId, id, true);
              if (!auth.state().isOpen()) {
                return true;
              }
              if (!now.isBefore(auth.expiresAt())) {
                if (repository.unsettled(runId, id).isEmpty()) {
                  expireLocked(runId, auth, now);
                  return true;
                }
                repository.markExpiryDue(runId, id);
              }
              return false;
            }));
  }

  private boolean usable(String runId, Authorization auth, Instant now) {
    if (auth.state() == AuthorizationState.EXPIRED) {
      return false;
    }
    if (!auth.state().isOpen()) {
      throw error(409, AUTHORIZATION_ALREADY_TERMINAL, "Authorization is " + auth.state());
    }
    if (!now.isBefore(auth.expiresAt())) {
      expireLocked(runId, auth, now);
      return false;
    }
    return true;
  }

  private Authorization expireLocked(String runId, Authorization auth, Instant now) {
    Authorization expired = release(runId, auth, AuthorizationState.EXPIRED);
    recordEvent(runId, auth.id(), "EXPIRE", null, null, null, null, now);
    return expired;
  }

  private Authorization release(String runId, Authorization auth, AuthorizationState state) {
    ledger.releaseHold(
        runId, auth.from(), new Money(auth.remainingHold(), auth.money().currency()));
    Authorization closed = auth.release(state);
    repository.update(runId, closed, wallClock.instant());
    return closed;
  }

  private Authorization requireAuthorization(String runId, String id, boolean lock) {
    return repository
        .find(runId, id, lock)
        .orElseThrow(() -> error(404, NOT_FOUND, "Authorization " + id + " was not found"));
  }

  private void requireNoUnsettled(String runId, String id) {
    repository
        .unsettled(runId, id)
        .ifPresent(
            capture -> {
              throw new AuthorizationException(
                  409,
                  RECONCILIATION_REQUIRED.code(),
                  "Resolve capture transfer " + capture.transferId() + " before changing the hold",
                  capture.transferId());
            });
  }

  private void validateRouting(String network, AccountRef from, AccountRef to, String currency) {
    try {
      registry.requireRoutable(network, from.institutionId(), Capability.ACCOUNT_DEBIT);
      registry.requireRoutable(network, from.institutionId(), Capability.ACCOUNT_CREDIT);
      registry.requireRoutable(network, to.institutionId(), Capability.ACCOUNT_CREDIT);
      if (!registry.network(network).currencies().contains(currency)) {
        throw error(422, INVALID_REQUEST, "Currency " + currency + " is unsupported on " + network);
      }
    } catch (RegistryException ex) {
      throw new AuthorizationException(422, ex.code(), ex.getMessage());
    }
  }

  private Event event(String runId, String scope, String key, String fingerprint) {
    Event event = repository.event(runId, scope, key).orElse(null);
    if (event != null && !Objects.equals(event.fingerprint(), fingerprint)) {
      throw error(
          409, IDEMPOTENCY_CONFLICT, "Idempotency-Key was used with a different operation or body");
    }
    return event;
  }

  private void recordEvent(
      String runId,
      String id,
      String operation,
      String scope,
      String key,
      String fingerprint,
      AuthorizationResponse body,
      Instant now) {
    repository.event(
        runId,
        id,
        operation,
        scope,
        key,
        fingerprint,
        body == null ? null : writeJson(body),
        wallClock.instant(),
        now);
  }

  private AuthorizationResponse response(String runId, Authorization auth, Transfer transfer) {
    List<String> captureIds =
        repository.settled(runId, auth.id()).stream().map(Capture::transferId).toList();
    return new AuthorizationResponse(
        auth.id(),
        auth.networkId(),
        dto(auth.from()),
        dto(auth.to()),
        auth.money().currency(),
        auth.state(),
        auth.money().amount().toPlainString(),
        auth.capturedAmount().toPlainString(),
        auth.voidedAmount().toPlainString(),
        auth.remainingHold().toPlainString(),
        auth.expiresAt(),
        captureIds,
        "SYNTHETIC",
        transfer != null ? transfer.getId() : null,
        transfer != null ? transfer.getState().name() : null);
  }

  private static AccountRefDto dto(AccountRef ref) {
    return new AccountRefDto(ref.institutionId(), ref.accountReference());
  }

  private static AccountRef account(AccountRefDto ref) {
    if (ref == null) {
      throw error(400, INVALID_REQUEST, "Both from and to accounts are required");
    }
    return AccountRef.of(
        identifier(ref.institutionId(), "institutionId"),
        identifier(ref.accountReference(), "accountReference"));
  }

  private static String identifier(String value, String field) {
    if (value == null || value.isBlank() || value.length() > 64) {
      throw error(400, INVALID_REQUEST, field + " must be between 1 and 64 characters");
    }
    return value;
  }

  private static BigDecimal amount(String value) {
    if (value == null || !value.matches("[0-9]{1,14}(\\.[0-9]{1,8})?")) {
      throw error(400, INVALID_REQUEST, "Amount requires up to 14 integer and 8 decimal digits");
    }
    BigDecimal amount = new BigDecimal(value).setScale(8, RoundingMode.UNNECESSARY);
    if (amount.signum() <= 0) {
      throw error(400, INVALID_REQUEST, "Amount must be positive");
    }
    return amount;
  }

  private static Duration ttl(AuthorizeRequest request) {
    if (request.ttl() == null) {
      return request.expiresAt() == null ? DEFAULT_TTL : null;
    }
    if (request.expiresAt() != null) {
      throw error(400, INVALID_REQUEST, "Use either ttl or expiresAt");
    }
    Duration duration = Duration.parse(request.ttl());
    if (duration.isZero() || duration.isNegative()) {
      throw error(400, INVALID_REQUEST, "ttl must be positive");
    }
    return duration;
  }

  private static Instant expiration(AuthorizeRequest request, Duration ttl, Instant now) {
    Instant result =
        (ttl == null ? request.expiresAt() : now.plus(ttl)).truncatedTo(ChronoUnit.MICROS);
    if (!result.isAfter(now) || result.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
      throw new DateTimeException(
          "Expiration must be a future instant in the supported date range");
    }
    return result;
  }

  private static void requireKey(String key) {
    if (key == null || key.isBlank() || key.length() < 8 || key.length() > 128) {
      throw error(
          400, MISSING_IDEMPOTENCY_KEY, "Idempotency-Key must be between 8 and 128 characters");
    }
  }

  private String fingerprint(Object... fields) {
    return writeJson(Arrays.asList(fields));
  }

  private String writeJson(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Cannot encode authorization data", ex);
    }
  }

  private AuthorizationResponse readResponse(String encoded) {
    try {
      return json.readValue(encoded, AuthorizationResponse.class);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Cannot decode authorization response", ex);
    }
  }

  private static AuthorizationException expired() {
    return error(409, AUTHORIZATION_EXPIRED, "Authorization has expired");
  }

  private static AuthorizationException error(int status, ApiErrorCode code, String message) {
    return new AuthorizationException(status, code.code(), message);
  }
}
