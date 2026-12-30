package io.github.mhnuk2007.finsim.scenario;

import io.github.mhnuk2007.finsim.core.PaymentLegEvidence;
import io.github.mhnuk2007.finsim.sim.BaseScenarioExecutor;
import io.github.mhnuk2007.finsim.sim.ScenarioDefinition;
import io.github.mhnuk2007.finsim.sim.ScenarioDefinition.AccountSpec;
import io.github.mhnuk2007.finsim.sim.ScenarioDefinition.ParticipantSpec;
import io.github.mhnuk2007.finsim.sim.ScenarioValidationException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * HTTP execution adapter for {@code finsim-sim}'s {@link
 * io.github.mhnuk2007.finsim.sim.ScenarioRunner}, executing scenario steps over real {@code
 * finsim/v1} HTTP calls against participant servers.
 */
public final class ScenarioHttpAdapter extends BaseScenarioExecutor {

  public record LegResponsePayload(
      String transactionId,
      String direction,
      String status,
      String reasonCode,
      String participantReference,
      String provenance)
      implements PaymentLegEvidence {}

  public record ErrorPayload(String code, String message) {}

  private static final RestClient.ResponseSpec.ErrorHandler REJECT_REDIRECT =
      (request, response) -> {
        throw new RestClientException("Unexpected participant redirect");
      };

  private final Map<String, String> participantBaseUrls;
  private final RestClient restClient;
  private final Map<String, BigDecimal> balances = new TreeMap<>();

  public ScenarioHttpAdapter(Map<String, String> participantBaseUrls, RestClient restClient) {
    this.participantBaseUrls =
        Map.copyOf(Objects.requireNonNull(participantBaseUrls, "participantBaseUrls required"));
    this.restClient = Objects.requireNonNull(restClient, "restClient required");
  }

  public static ScenarioHttpAdapter forParticipants(
      Map<String, String> participantBaseUrls, RestClient.Builder builder) {
    return new ScenarioHttpAdapter(participantBaseUrls, builder.build());
  }

  @Override
  protected void onInitialize(ScenarioDefinition scenario) {
    balances.clear();
    for (ParticipantSpec participant : scenario.participants()) {
      if (!participantBaseUrls.containsKey(participant.id())) {
        throw new ScenarioValidationException(
            "No HTTP baseUrl mapped for participant '%s'.".formatted(participant.id()));
      }
      for (AccountSpec acc : participant.accounts()) {
        balances.put(participant.id() + ":" + acc.reference(), acc.initialBalance());
      }
    }
  }

  @Override
  protected LegDispatchResult dispatchPaymentLeg(
      String targetInstitution,
      String idempotencyKey,
      Map<String, Object> payload,
      boolean sleepOnDelay,
      int delayMs) {
    if (sleepOnDelay && delayMs > 0) {
      try {
        Thread.sleep(delayMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    String url = paymentEndpointForTrace(targetInstitution);
    try {
      LegResponsePayload res =
          restClient
              .post()
              .uri(url)
              .header("Idempotency-Key", idempotencyKey)
              .contentType(MediaType.APPLICATION_JSON)
              .body(payload)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, REJECT_REDIRECT)
              .body(LegResponsePayload.class);
      var error =
          PaymentLegEvidence.validationError(
              res, (String) payload.get("transactionId"), (String) payload.get("direction"));
      if (error.isPresent()) {
        return LegDispatchResult.timedOut(error.get());
      }
      return switch (res.status()) {
        case "COMPLETED" -> LegDispatchResult.completed(res.participantReference());
        case "REJECTED" ->
            LegDispatchResult.rejected(res.reasonCode(), "Participant returned REJECTED");
        default -> LegDispatchResult.timedOut("Participant returned status: " + res.status());
      };
    } catch (ResourceAccessException ex) {
      return LegDispatchResult.timedOut(ex.getMessage());
    } catch (RestClientResponseException ex) {
      int code = ex.getStatusCode().value();
      if (code == 422 || code == 400 || code == 409) {
        ErrorPayload error = paymentError(ex);
        if (error != null) {
          return LegDispatchResult.rejected(error.code(), error.message());
        }
      }
      return LegDispatchResult.timedOut("HTTP " + code + ": " + ex.getMessage());
    } catch (RestClientException ex) {
      return LegDispatchResult.timedOut(ex.getMessage());
    }
  }

  @Override
  protected String paymentEndpointForTrace(String targetInstitution) {
    return normalizeUrl(participantBaseUrls.get(targetInstitution)) + "/finsim/v1/payments";
  }

  @Override
  protected Optional<LegQueryResult> fetchLegStatus(
      String targetInstitution, String transactionId, String direction) {
    String url = statusEndpointForTrace(targetInstitution, transactionId, direction);
    try {
      LegResponsePayload body =
          restClient
              .get()
              .uri(url)
              .retrieve()
              .onStatus(HttpStatusCode::is3xxRedirection, REJECT_REDIRECT)
              .body(LegResponsePayload.class);
      var error = PaymentLegEvidence.validationError(body, transactionId, direction);
      if (error.isPresent()) {
        throw new LegQueryFailedException(error.get());
      }
      Map<String, Object> raw = new LinkedHashMap<>();
      raw.put("transactionId", body.transactionId());
      raw.put("direction", body.direction());
      raw.put("status", body.status());
      if (body.reasonCode() != null) {
        raw.put("reasonCode", body.reasonCode());
      }
      if (body.participantReference() != null) {
        raw.put("participantReference", body.participantReference());
      }
      raw.put("provenance", body.provenance());
      return Optional.of(
          new LegQueryResult(body.status(), body.reasonCode(), body.participantReference(), raw));
    } catch (RestClientResponseException ex) {
      if (ex.getStatusCode().value() == 404) {
        // An empty result can authorize a resend. A generic 404 is inconclusive.
        ErrorPayload error = paymentError(ex);
        if (error != null && "LEG_NOT_FOUND".equals(error.code())) {
          return Optional.empty();
        }
      }
      throw new LegQueryFailedException(
          "HTTP " + ex.getStatusCode().value() + ": " + ex.getMessage(), ex);
    } catch (RestClientException ex) {
      throw new LegQueryFailedException(ex.getMessage(), ex);
    }
  }

  private static ErrorPayload paymentError(RestClientResponseException ex) {
    try {
      // Decoding straight into String fields would coerce numbers into valid-looking evidence.
      Map<?, ?> body = ex.getResponseBodyAs(Map.class);
      if (body != null
          && body.get("code") instanceof String code
          && !code.isBlank()
          && body.get("message") instanceof String message
          && !message.isBlank()) {
        return new ErrorPayload(code, message);
      }
      return null;
    } catch (RestClientException | IllegalStateException invalidBody) {
      return null;
    }
  }

  @Override
  protected String statusEndpointForTrace(
      String targetInstitution, String transactionId, String direction) {
    return normalizeUrl(participantBaseUrls.get(targetInstitution))
        + "/finsim/v1/payments/"
        + transactionId
        + "?leg="
        + direction;
  }

  @Override
  protected void onDebitConfirmed(
      String institutionId, String accountReference, BigDecimal amount) {
    balances.compute(
        institutionId + ":" + accountReference,
        (k, bal) -> (bal == null ? BigDecimal.ZERO : bal).subtract(amount));
  }

  @Override
  protected void onCreditConfirmed(
      String institutionId, String accountReference, BigDecimal amount) {
    balances.compute(
        institutionId + ":" + accountReference,
        (k, bal) -> (bal == null ? BigDecimal.ZERO : bal).add(amount));
  }

  @Override
  protected void onReversalConfirmed(
      String institutionId, String accountReference, BigDecimal amount) {
    balances.compute(
        institutionId + ":" + accountReference,
        (k, bal) -> (bal == null ? BigDecimal.ZERO : bal).add(amount));
  }

  @Override
  public Map<String, BigDecimal> balances() {
    return Map.copyOf(balances);
  }

  private static String normalizeUrl(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }
}
