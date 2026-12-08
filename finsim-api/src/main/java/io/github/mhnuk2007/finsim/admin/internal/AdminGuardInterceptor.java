package io.github.mhnuk2007.finsim.admin.internal;

import io.github.mhnuk2007.finsim.core.ApiErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Rejects guarded mutating routes with 403 {@code ADMIN_DISABLED} when their toggle is off and the
 * request carries no valid admin bearer token.
 *
 * <p>Routes are matched on the route template Spring MVC actually selected ({@link
 * HandlerMapping#BEST_MATCHING_PATTERN_ATTRIBUTE}) plus the HTTP method, not on the raw request
 * URI, so path tricks such as duplicate slashes, encoded characters, or matrix parameters cannot
 * reach a handler without passing through this check. As a {@link HandlerInterceptor} it runs after
 * Spring's CORS interceptor, so browser clients see the 403 body rather than a CORS failure.
 */
final class AdminGuardInterceptor implements HandlerInterceptor {

  /** Which toggle governs a guarded route. */
  enum Scope {
    REGISTRY,
    FAULTS
  }

  /** Guarded routes: {@code "METHOD route-template"} to scope. GET routes are never guarded. */
  static final Map<String, Scope> GUARDED_ROUTES =
      Map.of(
          "POST /api/v1/networks", Scope.REGISTRY,
          "POST /api/v1/institutions", Scope.REGISTRY,
          "PATCH /api/v1/institutions/{id}", Scope.REGISTRY,
          "POST /api/v1/networks/{networkId}/members", Scope.REGISTRY,
          "DELETE /api/v1/networks/{networkId}/members/{institutionId}", Scope.REGISTRY,
          "POST /api/v1/faults", Scope.FAULTS,
          "DELETE /api/v1/faults", Scope.FAULTS,
          "DELETE /api/v1/faults/{faultId}", Scope.FAULTS);

  private static final String BEARER_PREFIX = "bearer ";

  private final AdminGuardProperties properties;
  private final byte[] tokenDigest;

  AdminGuardInterceptor(AdminGuardProperties properties) {
    this.properties = properties;
    this.tokenDigest = properties.tokenConfigured() ? sha256(properties.adminToken()) : null;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws IOException {
    Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    if (pattern == null) {
      return true;
    }
    Scope scope = GUARDED_ROUTES.get(request.getMethod() + " " + pattern);
    if (scope == null || isEnabled(scope) || hasValidToken(request)) {
      return true;
    }
    reject(response, scope);
    return false;
  }

  private boolean isEnabled(Scope scope) {
    return switch (scope) {
      case REGISTRY -> properties.adminEnabled();
      case FAULTS -> properties.faultInjectionEnabled();
    };
  }

  private boolean hasValidToken(HttpServletRequest request) {
    if (tokenDigest == null) {
      return false;
    }
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null
        || header.length() <= BEARER_PREFIX.length()
        || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
      return false;
    }
    String presented = header.substring(BEARER_PREFIX.length()).strip();
    // Comparing fixed-length digests keeps the check constant-time regardless of token length.
    return MessageDigest.isEqual(tokenDigest, sha256(presented));
  }

  private static void reject(HttpServletResponse response, Scope scope) throws IOException {
    String toggle =
        scope == Scope.REGISTRY
            ? "finsim.platform.admin-enabled"
            : "finsim.platform.fault-injection-enabled";
    String body =
        "{\"code\":\""
            + ApiErrorCode.ADMIN_DISABLED.code()
            + "\",\"message\":\"This administrative endpoint is disabled on this deployment ("
            + toggle
            + "=false). Send a valid admin bearer token to use it.\"}";
    response.setStatus(HttpStatus.FORBIDDEN.value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(body);
  }

  private static byte[] sha256(String value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by every Java platform", e);
    }
  }
}
