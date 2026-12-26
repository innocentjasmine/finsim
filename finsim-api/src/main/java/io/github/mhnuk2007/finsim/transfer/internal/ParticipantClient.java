package io.github.mhnuk2007.finsim.transfer.internal;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mhnuk2007.finsim.core.AtmDispenseStatus;
import io.github.mhnuk2007.finsim.core.DispenseConservation;
import io.github.mhnuk2007.finsim.core.IpAddressSupport;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class ParticipantClient {

  private final RestClient restClient;
  private final boolean allowPrivateAddresses;
  private final Set<String> internalHosts;

  public ParticipantClient() {
    this(true);
  }

  public ParticipantClient(boolean allowPrivateAddresses) {
    this(allowPrivateAddresses, List.of());
  }

  @Autowired
  public ParticipantClient(
      @Value("${finsim.registry.allow-private-addresses:true}") boolean allowPrivateAddresses,
      @Value("${finsim.registry.internal-hosts:}") List<String> internalHosts) {
    this(Duration.ofSeconds(2), Duration.ofSeconds(4), allowPrivateAddresses, internalHosts);
  }

  public ParticipantClient(Duration connectTimeout, Duration readTimeout) {
    this(connectTimeout, readTimeout, true);
  }

  public ParticipantClient(
      Duration connectTimeout, Duration readTimeout, boolean allowPrivateAddresses) {
    this(connectTimeout, readTimeout, allowPrivateAddresses, List.of());
  }

  public ParticipantClient(
      Duration connectTimeout,
      Duration readTimeout,
      boolean allowPrivateAddresses,
      Collection<String> internalHosts) {
    SimpleClientHttpRequestFactory factory =
        new SimpleClientHttpRequestFactory() {
          @Override
          protected void prepareConnection(HttpURLConnection connection, String httpMethod)
              throws IOException {
            super.prepareConnection(connection, httpMethod);
            // Issue #188: never auto-follow redirects (the JDK follows GET redirects by default).
            connection.setInstanceFollowRedirects(false);
          }
        };
    factory.setConnectTimeout(connectTimeout);
    factory.setReadTimeout(readTimeout);
    this.restClient = RestClient.builder().requestFactory(factory).build();
    this.allowPrivateAddresses = allowPrivateAddresses;
    this.internalHosts = IpAddressSupport.normalizeHosts(internalHosts);
  }

  ParticipantClient(RestClient restClient) {
    this(restClient, true);
  }

  ParticipantClient(RestClient restClient, boolean allowPrivateAddresses) {
    this(restClient, allowPrivateAddresses, List.of());
  }

  ParticipantClient(
      RestClient restClient, boolean allowPrivateAddresses, Collection<String> internalHosts) {
    this.restClient = restClient;
    this.allowPrivateAddresses = allowPrivateAddresses;
    this.internalHosts = IpAddressSupport.normalizeHosts(internalHosts);
  }

  public enum CallStatus {
    COMPLETED,
    REJECTED,
    TIMED_OUT
  }

  public record PaymentCallOutcome(
      CallStatus status, String reasonCode, String participantReference, String errorMessage) {

    public static PaymentCallOutcome completed(String participantReference) {
      return new PaymentCallOutcome(CallStatus.COMPLETED, null, participantReference, null);
    }

    public static PaymentCallOutcome rejected(String reasonCode, String message) {
      return new PaymentCallOutcome(CallStatus.REJECTED, reasonCode, null, message);
    }

    public static PaymentCallOutcome timedOut(String message) {
      return new PaymentCallOutcome(CallStatus.TIMED_OUT, null, null, message);
    }
  }

  public record LegRequestPayload(
      String transactionId,
      String direction,
      String accountReference,
      MoneyPayload money,
      String reference,
      @JsonInclude(JsonInclude.Include.NON_NULL) String reversalOf,
      String provenance) {}

  public record MoneyPayload(String amount, String currency) {}

  public record LegResponsePayload(
      String transactionId,
      String direction,
      String status,
      String reasonCode,
      String participantReference,
      String provenance) {}

  public record ParticipantErrorPayload(String code, String message) {}

  public enum AtmCallStatus {
    COMPLETED,
    DIAGNOSTICS_PENDING,
    REJECTED,
    INVALID_PAYLOAD,
    TIMED_OUT
  }

  public record AtmDispenseRequestPayload(
      String transactionId,
      String terminalId,
      MoneyPayload money,
      String reference,
      String provenance) {}

  public record AtmDispenseResponsePayload(
      String eventType,
      String terminalId,
      String transactionId,
      String currency,
      String requestedAmount,
      String dispensedAmount,
      String unfulfilledAmount,
      String status,
      String reasonCode,
      String provenance) {}

  public record AtmCallOutcome(
      AtmCallStatus status,
      AtmDispenseResponsePayload response,
      String reasonCode,
      String errorMessage) {

    public static AtmCallOutcome completed(AtmDispenseResponsePayload response) {
      return new AtmCallOutcome(AtmCallStatus.COMPLETED, response, response.reasonCode(), null);
    }

    public static AtmCallOutcome diagnosticsPending(AtmDispenseResponsePayload response) {
      return new AtmCallOutcome(
          AtmCallStatus.DIAGNOSTICS_PENDING, response, response.reasonCode(), null);
    }

    public static AtmCallOutcome rejected(String reasonCode, String message) {
      return new AtmCallOutcome(AtmCallStatus.REJECTED, null, reasonCode, message);
    }

    public static AtmCallOutcome invalidPayload(String message) {
      return new AtmCallOutcome(
          AtmCallStatus.INVALID_PAYLOAD, null, "ATM_CONFLICTING_OUTCOME", message);
    }

    public static AtmCallOutcome timedOut(String message) {
      return new AtmCallOutcome(AtmCallStatus.TIMED_OUT, null, null, message);
    }
  }

  /**
   * Dispatches a payment leg (DEBIT or CREDIT) to a participant bank.
   *
   * @param baseUrl the participant base URL (e.g. http://localhost:9001)
   * @param idempotencyKey the idempotency key for this leg
   * @param request the payment leg payload
   * @return the outcome (COMPLETED, REJECTED, or TIMED_OUT)
   */
  public PaymentCallOutcome applyLeg(
      String baseUrl, String idempotencyKey, LegRequestPayload request) {
    String url = normalizeUrl(baseUrl) + "/finsim/v1/payments";
    try {
      validateTargetSafety(url);
      LegResponsePayload response =
          restClient
              .post()
              .uri(url)
              .header("Idempotency-Key", idempotencyKey)
              .contentType(MediaType.APPLICATION_JSON)
              .body(request)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, ParticipantClient::rejectRedirect)
              .body(LegResponsePayload.class);

      validateLeg(response, request.transactionId(), request.direction());
      return switch (response.status()) {
        case "COMPLETED" -> PaymentCallOutcome.completed(response.participantReference());
        case "REJECTED" ->
            PaymentCallOutcome.rejected(
                response.reasonCode(), "Participant returned REJECTED status");
        default ->
            PaymentCallOutcome.timedOut(
                "Participant returned asynchronous status: " + response.status());
      };
    } catch (SecurityException ex) {
      return PaymentCallOutcome.rejected("ROUTING_ERROR", ex.getMessage());
    } catch (ResourceAccessException ex) {
      // Timeout, connection failure, or unresolvable host -> UNKNOWN outcome
      return PaymentCallOutcome.timedOut(ex.getMessage());
    } catch (RestClientResponseException ex) {
      int statusCode = ex.getStatusCode().value();
      if (statusCode == 422 || statusCode == 400 || statusCode == 409) {
        ParticipantErrorPayload error = paymentError(ex);
        if (error == null) {
          return PaymentCallOutcome.timedOut(
              "Invalid participant error body for HTTP " + statusCode);
        }
        return PaymentCallOutcome.rejected(error.code(), error.message());
      }
      // Includes rejected 3xx redirects: an uncertain outcome, never a confirmed one.
      return PaymentCallOutcome.timedOut(
          "HTTP " + ex.getStatusCode().value() + ": " + ex.getMessage());
    } catch (Exception ex) {
      return PaymentCallOutcome.timedOut(ex.getMessage());
    }
  }

  /** A reply that cannot establish whether the requested payment leg took effect. */
  static final class IndeterminateLegException extends RestClientException {
    IndeterminateLegException(String reason) {
      super(reason);
    }
  }

  /**
   * Returns a matching leg or, only for a contractual 404 LEG_NOT_FOUND, an empty result. Protocol
   * and transport failures propagate to the resolver's UNKNOWN path. In particular, absence
   * authorizes a retry in some ADR 0001 branches, so never infer it from an empty body.
   */
  public Optional<LegResponsePayload> queryLegStatus(
      String baseUrl, String transactionId, String direction) {
    String leg = direction.toUpperCase(Locale.ROOT);
    String url = normalizeUrl(baseUrl) + "/finsim/v1/payments/" + transactionId + "?leg=" + leg;
    validateTargetSafety(url);
    try {
      LegResponsePayload response =
          restClient
              .get()
              .uri(url)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, ParticipantClient::rejectRedirect)
              .body(LegResponsePayload.class);
      validateLeg(response, transactionId, leg);
      return Optional.of(response);
    } catch (RestClientResponseException ex) {
      if (ex.getStatusCode().value() != 404) {
        throw ex;
      }
      ParticipantErrorPayload error = paymentError(ex);
      if (error != null && "LEG_NOT_FOUND".equals(error.code())) {
        return Optional.empty();
      }
      throw new IndeterminateLegException("Participant 404 without a valid LEG_NOT_FOUND error");
    }
  }

  private static ParticipantErrorPayload paymentError(RestClientResponseException ex) {
    try {
      // Decoding straight into String fields would coerce numbers into valid-looking evidence.
      Map<?, ?> body = ex.getResponseBodyAs(Map.class);
      if (body != null
          && body.get("code") instanceof String code
          && !code.isBlank()
          && body.get("message") instanceof String message
          && !message.isBlank()) {
        return new ParticipantErrorPayload(code, message);
      }
      return null;
    } catch (RestClientException | IllegalStateException invalidBody) {
      return null;
    }
  }

  private static void validateLeg(
      LegResponsePayload response, String transactionId, String direction) {
    if (response == null || response.status() == null || response.status().isBlank()) {
      throw new IndeterminateLegException("Participant returned an empty leg or missing status");
    }
    if (!transactionId.equals(response.transactionId())) {
      throw new IndeterminateLegException("Participant leg transactionId mismatch");
    }
    if (!direction.equals(response.direction())) {
      throw new IndeterminateLegException("Participant leg direction mismatch");
    }
    if (!"SYNTHETIC".equals(response.provenance())) {
      throw new IndeterminateLegException("Participant leg requires SYNTHETIC provenance");
    }
    switch (response.status()) {
      case "COMPLETED", "ACCEPTED" -> {}
      case "REJECTED" -> {
        if (response.reasonCode() == null || response.reasonCode().isBlank()) {
          throw new IndeterminateLegException("Rejected participant leg missing reasonCode");
        }
      }
      case "PENDING" ->
          throw new IndeterminateLegException("Participant returned asynchronous status: PENDING");
      default ->
          throw new IndeterminateLegException(
              "Unrecognized participant leg status: " + response.status());
    }
  }

  /** Issues an idempotent physical cash dispense command to an ATM participant. */
  public AtmCallOutcome dispenseCash(
      String baseUrl, String idempotencyKey, AtmDispenseRequestPayload request) {
    String url = normalizeUrl(baseUrl) + "/finsim/v1/atm/dispenses";
    try {
      validateTargetSafety(url);
      AtmDispenseResponsePayload response =
          restClient
              .post()
              .uri(url)
              .header("Idempotency-Key", idempotencyKey)
              .contentType(MediaType.APPLICATION_JSON)
              .body(request)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, ParticipantClient::rejectRedirect)
              .body(AtmDispenseResponsePayload.class);

      return validateAtmResponse(response);
    } catch (SecurityException ex) {
      return AtmCallOutcome.rejected("ROUTING_ERROR", ex.getMessage());
    } catch (ResourceAccessException ex) {
      return AtmCallOutcome.timedOut(ex.getMessage());
    } catch (RestClientResponseException ex) {
      int statusCode = ex.getStatusCode().value();
      if (statusCode == 422 || statusCode == 400 || statusCode == 409) {
        try {
          ParticipantErrorPayload error = ex.getResponseBodyAs(ParticipantErrorPayload.class);
          String code = error != null && error.code() != null ? error.code() : "ATM_HARDWARE_FAULT";
          String message = error != null ? error.message() : ex.getMessage();
          return AtmCallOutcome.rejected(code, message);
        } catch (Exception ignored) {
          return AtmCallOutcome.rejected("ATM_HARDWARE_FAULT", ex.getResponseBodyAsString());
        }
      }
      return AtmCallOutcome.timedOut("HTTP " + ex.getStatusCode().value() + ": " + ex.getMessage());
    } catch (Exception ex) {
      return AtmCallOutcome.timedOut(ex.getMessage());
    }
  }

  /** A reply that cannot establish the physical dispense outcome of an ATM withdrawal. */
  static final class IndeterminateAtmStatusException extends RestClientException {
    IndeterminateAtmStatusException(String reason) {
      super(reason);
    }
  }

  /**
   * Queries an ATM participant for authoritative physical dispense status during resolution.
   *
   * <p>Returns a validated status payload or, only for a contractual {@code 404 LEG_NOT_FOUND}, an
   * empty result. Empty 2xx bodies, malformed payloads, unrelated 404s, mismatched identity or
   * provenance, contradictory amounts, and transport/5xx errors propagate so the withdrawal remains
   * {@code UNKNOWN / QUERY_DISPENSE} without issuing premature compensation.
   */
  public Optional<AtmDispenseResponsePayload> queryAtmDispenseStatus(
      String baseUrl, String transactionId) {
    String url = normalizeUrl(baseUrl) + "/finsim/v1/atm/dispenses/" + transactionId;
    validateTargetSafety(url);
    try {
      AtmDispenseResponsePayload response =
          restClient
              .get()
              .uri(url)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, ParticipantClient::rejectRedirect)
              .body(AtmDispenseResponsePayload.class);
      validateAtmStatus(response, transactionId);
      return Optional.of(response);
    } catch (RestClientResponseException ex) {
      if (ex.getStatusCode().value() != 404) {
        throw ex;
      }
      ParticipantErrorPayload error = paymentError(ex);
      if (error != null && "LEG_NOT_FOUND".equals(error.code())) {
        return Optional.empty();
      }
      throw new IndeterminateAtmStatusException(
          "ATM participant 404 without a valid LEG_NOT_FOUND error");
    }
  }

  private static void validateAtmStatus(AtmDispenseResponsePayload response, String transactionId) {
    if (response == null || response.status() == null || response.status().isBlank()) {
      throw new IndeterminateAtmStatusException(
          "ATM participant returned an empty or missing dispense status");
    }
    if (!transactionId.equals(response.transactionId())) {
      throw new IndeterminateAtmStatusException("ATM dispense status transactionId mismatch");
    }
    if (response.terminalId() == null || response.terminalId().isBlank()) {
      throw new IndeterminateAtmStatusException("ATM dispense status missing terminalId");
    }
    if (!"SYNTHETIC".equals(response.provenance())) {
      throw new IndeterminateAtmStatusException(
          "ATM dispense status requires SYNTHETIC provenance");
    }
    AtmDispenseStatus parsedStatus;
    try {
      parsedStatus = AtmDispenseStatus.valueOf(response.status().trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new IndeterminateAtmStatusException(
          "Unrecognized ATM dispense status: " + response.status());
    }
    try {
      DispenseConservation.parse(
          response.requestedAmount(),
          response.dispensedAmount(),
          response.unfulfilledAmount(),
          response.currency(),
          parsedStatus);
    } catch (IllegalArgumentException ex) {
      throw new IndeterminateAtmStatusException("Invalid ATM dispense amounts: " + ex.getMessage());
    }
  }

  private static AtmCallOutcome validateAtmResponse(AtmDispenseResponsePayload response) {
    if (response == null || response.status() == null || response.status().isBlank()) {
      return AtmCallOutcome.timedOut("ATM participant returned empty or missing dispense response");
    }
    AtmDispenseStatus parsedStatus;
    try {
      parsedStatus = AtmDispenseStatus.valueOf(response.status().trim().toUpperCase());
    } catch (IllegalArgumentException ex) {
      return AtmCallOutcome.invalidPayload(
          "Unrecognized ATM dispense status (participants must never emit UNKNOWN): "
              + response.status());
    }
    try {
      DispenseConservation.parse(
          response.requestedAmount(),
          response.dispensedAmount(),
          response.unfulfilledAmount(),
          response.currency(),
          parsedStatus);
    } catch (IllegalArgumentException ex) {
      return AtmCallOutcome.invalidPayload(ex.getMessage());
    }
    return parsedStatus == AtmDispenseStatus.DIAGNOSTICS_PENDING
        ? AtmCallOutcome.diagnosticsPending(response)
        : AtmCallOutcome.completed(response);
  }

  /**
   * Validates the outbound target before any request is dispatched. Fails closed: a missing host,
   * an unresolvable host, or an empty resolution result never allows the request through.
   *
   * <p>Residual limitation (DNS rebinding): addresses are validated here, but the HTTP client
   * resolves the hostname again when it connects. A resolver controlled by an attacker could return
   * a different address at connect time. Closing that gap requires validating at connect time (for
   * example a custom DNS resolver in the HTTP client) and is tracked separately from #188.
   */
  private void validateTargetSafety(String targetUrl) {
    URI uri = URI.create(targetUrl);
    String rawHost = uri.getHost();
    if (rawHost == null || rawHost.isBlank()) {
      throw new SecurityException(
          "Outbound participant call rejected: target URL has no valid host");
    }
    String host = IpAddressSupport.normalizeHost(rawHost);
    if (host.isBlank()) {
      throw new SecurityException(
          "Outbound participant call rejected: target URL has no valid host");
    }
    boolean isInternalHost = internalHosts.contains(host);

    InetAddress[] addresses;
    try {
      addresses = resolveHostAddresses(host);
    } catch (UnknownHostException ex) {
      // Fail closed, but as an uncertain outcome (TIMED_OUT), not a definitive rejection.
      throw new ResourceAccessException("Participant host could not be resolved: " + rawHost, ex);
    }
    if (addresses == null || addresses.length == 0) {
      throw new ResourceAccessException("Participant host resolved to no addresses: " + rawHost);
    }

    for (InetAddress address : addresses) {
      if (IpAddressSupport.isLinkLocalOrAnyLocal(address)) {
        throw new SecurityException(
            "Outbound participant call rejected: link-local or metadata address is not allowed ("
                + rawHost
                + ")");
      }
      if (!allowPrivateAddresses
          && !isInternalHost
          && IpAddressSupport.isPrivateOrLoopback(address)) {
        throw new SecurityException(
            "Outbound participant call rejected: private or loopback address is not allowed in production ("
                + rawHost
                + ")");
      }
    }
  }

  InetAddress[] resolveHostAddresses(String host) throws UnknownHostException {
    return InetAddress.getAllByName(host);
  }

  /**
   * Redirects are never followed and never interpreted as an outcome. Headers are deliberately not
   * copied into the exception so an attacker-chosen Location cannot reach logs or error output.
   */
  private static void rejectRedirect(HttpRequest request, ClientHttpResponse response)
      throws IOException {
    throw new RestClientResponseException(
        "Participant returned an unexpected redirect; redirects are not followed",
        response.getStatusCode(),
        response.getStatusText(),
        new HttpHeaders(),
        null,
        null);
  }

  private static String normalizeUrl(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }
}
