package com.openregistry.engine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The addresses a BPMN connector may call, as beans that a process variable cannot replace
 * (docs/cib7.md).
 */
@Configuration
public class OutboundConfiguration {

  @Bean(name = "patchbayBaseUrl")
  public String patchbayBaseUrl(@Value("${PATCHBAY_URL:http://localhost:8103}") String url) {
    return url;
  }

  @Bean(name = "backendBaseUrl")
  public String backendBaseUrl(@Value("${BACKEND_URL:http://localhost:8101}") String url) {
    return url;
  }

  @Bean(name = "registryBaseUrl")
  public String registryBaseUrl(@Value("${REGISTRY_URL:http://localhost:9911}") String url) {
    return url;
  }

  @Bean(name = "documentsBaseUrl")
  public String documentsBaseUrl(@Value("${DOCUMENTS_URL:http://localhost:8104}") String url) {
    return url;
  }
}
