package com.openregistry.engine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The three outbound addresses a BPMN connector may use (docs/service-files.md).
 *
 * <p>The engine reaches external systems (mail, PDF rendering, a pack's own systems) only through
 * Patchbay integrations, at {@code ${patchbayBaseUrl}/api/v1/integrations/<slug>}; the backend only
 * at its own address, {@code ${backendBaseUrl}/api/...}; and the domain registry, the platform's
 * own data, directly at {@code ${registryBaseUrl}/rpc/<function>}. Patchbay holds each external
 * system's address, mapping and secrets, so the engine knows none of them. All three names are in
 * {@link ReservedBeansPlugin#RESERVED_NAMES}, so a process variable cannot redirect a connector,
 * and {@link OutboundCredentialsInterceptor} attaches each credential only to its own destination.
 *
 * <p>The {@code localhost} defaults serve {@code mvn spring-boot:run}; Docker sets {@code
 * PATCHBAY_URL}, {@code BACKEND_URL} and {@code REGISTRY_URL}.
 */
@Configuration
public class OutboundConfiguration {

  @Bean(name = "patchbayBaseUrl")
  public String patchbayBaseUrl(@Value("${PATCHBAY_URL:http://localhost:8090}") String url) {
    return url;
  }

  @Bean(name = "backendBaseUrl")
  public String backendBaseUrl(@Value("${BACKEND_URL:http://localhost:8085}") String url) {
    return url;
  }

  @Bean(name = "registryBaseUrl")
  public String registryBaseUrl(@Value("${REGISTRY_URL:http://localhost:9911}") String url) {
    return url;
  }
}
