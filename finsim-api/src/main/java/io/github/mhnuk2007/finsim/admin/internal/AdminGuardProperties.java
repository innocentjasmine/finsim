package io.github.mhnuk2007.finsim.admin.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code finsim.platform} that guard mutating administrative routes (issue #177).
 *
 * <p>Local development keeps every toggle enabled so the API stays zero-friction. {@code
 * application-prod.yml} turns the toggles off; an operator can still call guarded routes by sending
 * {@code Authorization: Bearer <adminToken>}.
 *
 * @param adminEnabled when {@code false}, registry mutations (create network, register or update
 *     institution, add or remove network member) return 403 {@code ADMIN_DISABLED} unless a valid
 *     admin token is sent
 * @param faultInjectionEnabled when {@code false}, fault-rule create, clear, and delete return 403
 *     {@code ADMIN_DISABLED} unless a valid admin token is sent. Kept separate from {@code
 *     adminEnabled} so a hosted Cockpit sandbox can stay interactive while the registry stays
 *     locked
 * @param adminToken optional operator token. Blank means no token is accepted. Never logged
 */
@ConfigurationProperties(prefix = "finsim.platform")
public record AdminGuardProperties(
    @DefaultValue("true") boolean adminEnabled,
    @DefaultValue("true") boolean faultInjectionEnabled,
    String adminToken) {

  /** Shortest admin token accepted at startup, to rule out guessable values. */
  static final int MIN_TOKEN_LENGTH = 32;

  public AdminGuardProperties {
    adminToken = adminToken == null ? "" : adminToken.strip();
    if (!adminToken.isEmpty() && adminToken.length() < MIN_TOKEN_LENGTH) {
      throw new IllegalStateException(
          "finsim.platform.admin-token (FINSIM_ADMIN_TOKEN) must be at least "
              + MIN_TOKEN_LENGTH
              + " characters; generate one with `openssl rand -hex 32`.");
    }
  }

  boolean tokenConfigured() {
    return !adminToken.isEmpty();
  }

  /** Redacts the token so it never reaches logs, actuator output, or error messages. */
  @Override
  public String toString() {
    return "AdminGuardProperties[adminEnabled=%s, faultInjectionEnabled=%s, adminToken=%s]"
        .formatted(
            adminEnabled, faultInjectionEnabled, tokenConfigured() ? "<redacted>" : "<unset>");
  }
}
