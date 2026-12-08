package io.github.mhnuk2007.finsim.admin.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the admin guard for mutating {@code /api/v1/*} routes (issue #177). */
@Configuration
@EnableConfigurationProperties(AdminGuardProperties.class)
class AdminGuardConfiguration implements WebMvcConfigurer {

  private static final Logger log = LoggerFactory.getLogger(AdminGuardConfiguration.class);

  private final AdminGuardProperties properties;

  AdminGuardConfiguration(AdminGuardProperties properties) {
    this.properties = properties;
    log.info(
        "Admin guard: registry mutations {}, fault injection {}, admin token {}.",
        properties.adminEnabled() ? "open" : "guarded",
        properties.faultInjectionEnabled() ? "open" : "guarded",
        properties.tokenConfigured() ? "configured" : "not configured");
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    // Not path-restricted: the interceptor keys on the route template Spring MVC selected, so it
    // cannot be skipped by a request path that the interceptor's own matcher would read
    // differently.
    registry.addInterceptor(new AdminGuardInterceptor(properties));
  }
}
