package com.openregistry.engine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The portal's address for links in emails, as the browser sees it, not a Docker name. */
@Configuration
public class FrontendConfiguration {

  @Bean(name = "frontendBaseUrl")
  public String frontendBaseUrl(@Value("${FRONTEND_BASE_URL:http://localhost:5173}") String url) {
    return url;
  }
}
