package io.github.mhnuk2007.finsim.admin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

/** Issue #177: unit checks for the admin guard that need no database or server. */
class AdminGuardInterceptorTest {

  private static final String TOKEN = "unit-admin-token-0123456789abcdef0123456789abcdef";

  private static MockHttpServletRequest request(String method, String routeTemplate) {
    MockHttpServletRequest request = new MockHttpServletRequest(method, routeTemplate);
    request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, routeTemplate);
    return request;
  }

  private static boolean allowed(AdminGuardProperties properties, MockHttpServletRequest request)
      throws Exception {
    return new AdminGuardInterceptor(properties)
        .preHandle(request, new MockHttpServletResponse(), new Object());
  }

  @Test
  @DisplayName("Every guarded route is rejected when its toggle is off")
  void guardedRoutesRejected() throws Exception {
    AdminGuardProperties locked = new AdminGuardProperties(false, false, null);
    for (String route : AdminGuardInterceptor.GUARDED_ROUTES.keySet()) {
      String[] parts = route.split(" ", 2);
      MockHttpServletResponse response = new MockHttpServletResponse();

      boolean proceed =
          new AdminGuardInterceptor(locked)
              .preHandle(request(parts[0], parts[1]), response, new Object());

      assertThat(proceed).as(route).isFalse();
      assertThat(response.getStatus()).as(route).isEqualTo(403);
      assertThat(response.getContentType()).as(route).startsWith("application/json");
      assertThat(response.getContentAsString()).as(route).contains("\"code\":\"ADMIN_DISABLED\"");
    }
  }

  @Test
  @DisplayName("The covered route set matches issue #177, #252, #266, and #271")
  void guardedRouteSet() {
    assertThat(AdminGuardInterceptor.GUARDED_ROUTES)
        .containsOnlyKeys(
            "POST /api/v1/networks",
            "POST /api/v1/institutions",
            "PATCH /api/v1/institutions/{id}",
            "POST /api/v1/networks/{networkId}/members",
            "DELETE /api/v1/networks/{networkId}/members/{institutionId}",
            "POST /api/v1/faults",
            "DELETE /api/v1/faults",
            "DELETE /api/v1/faults/{faultId}");
  }

  @Test
  @DisplayName("Read routes, other methods, and unmatched requests pass through")
  void unguardedRequestsPass() throws Exception {
    AdminGuardProperties locked = new AdminGuardProperties(false, false, null);

    assertThat(allowed(locked, request("GET", "/api/v1/networks"))).isTrue();
    assertThat(allowed(locked, request("GET", "/api/v1/institutions/bank-a"))).isTrue();
    assertThat(allowed(locked, request("GET", "/api/v1/faults"))).isTrue();
    assertThat(allowed(locked, request("OPTIONS", "/api/v1/networks"))).isTrue();
    assertThat(allowed(locked, new MockHttpServletRequest("POST", "/api/v1/networks"))).isTrue();
  }

  @Test
  @DisplayName("Toggles are independent")
  void togglesAreIndependent() throws Exception {
    AdminGuardProperties faultsOpen = new AdminGuardProperties(false, true, null);

    assertThat(allowed(faultsOpen, request("POST", "/api/v1/faults"))).isTrue();
    assertThat(allowed(faultsOpen, request("DELETE", "/api/v1/faults"))).isTrue();
    assertThat(allowed(faultsOpen, request("POST", "/api/v1/networks"))).isFalse();
    assertThat(allowed(faultsOpen, request("PATCH", "/api/v1/institutions/{id}"))).isFalse();
    assertThat(
            allowed(
                faultsOpen,
                request("DELETE", "/api/v1/networks/{networkId}/members/{institutionId}")))
        .isFalse();

    AdminGuardProperties registryOpen = new AdminGuardProperties(true, false, null);

    assertThat(allowed(registryOpen, request("POST", "/api/v1/networks"))).isTrue();
    assertThat(allowed(registryOpen, request("PATCH", "/api/v1/institutions/{id}"))).isTrue();
    assertThat(allowed(registryOpen, request("DELETE", "/api/v1/faults"))).isFalse();
    assertThat(allowed(registryOpen, request("DELETE", "/api/v1/faults/{faultId}"))).isFalse();
  }

  @Test
  @DisplayName("Only an exact bearer token unlocks guarded routes")
  void bearerToken() throws Exception {
    AdminGuardProperties locked = new AdminGuardProperties(false, false, TOKEN);

    for (String good : new String[] {"Bearer " + TOKEN, "bearer " + TOKEN, "BEARER  " + TOKEN}) {
      MockHttpServletRequest request = request("POST", "/api/v1/networks");
      request.addHeader("Authorization", good);
      assertThat(allowed(locked, request)).as(good).isTrue();
    }
    for (String bad :
        new String[] {
          "Bearer " + TOKEN + "x",
          "Bearer " + TOKEN.substring(1),
          "Bearer " + TOKEN.toUpperCase(),
          "Basic " + TOKEN,
          TOKEN,
          "Bearer",
          "Bearer ",
          ""
        }) {
      MockHttpServletRequest request = request("POST", "/api/v1/networks");
      request.addHeader("Authorization", bad);
      assertThat(allowed(locked, request)).as(bad).isFalse();
    }
  }

  @Test
  @DisplayName("Without a configured token no Authorization header unlocks guarded routes")
  void noTokenConfigured() throws Exception {
    AdminGuardProperties locked = new AdminGuardProperties(false, false, "   ");
    MockHttpServletRequest request = request("POST", "/api/v1/networks");
    request.addHeader("Authorization", "Bearer ");

    assertThat(allowed(locked, request)).isFalse();
  }

  @Test
  @DisplayName("Short tokens fail fast and the token never appears in toString")
  void tokenValidationAndRedaction() {
    assertThatThrownBy(() -> new AdminGuardProperties(false, false, "too-short"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("at least 32 characters")
        .hasMessageNotContaining("too-short");

    AdminGuardProperties properties = new AdminGuardProperties(false, false, TOKEN);
    assertThat(properties.toString()).doesNotContain(TOKEN).contains("<redacted>");
  }
}
