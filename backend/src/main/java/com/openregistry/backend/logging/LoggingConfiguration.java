package com.openregistry.backend.logging;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Runs {@link MdcUserFilter} one step after Spring Security (order -100), so the user is known. */
@Configuration
public class LoggingConfiguration {

  private static final int AFTER_SPRING_SECURITY = -99;

  @Bean
  public FilterRegistrationBean<MdcUserFilter> mdcUserFilter(Environment environment) {
    String userNameAttribute =
        environment.getProperty("app.keycloak.user-name-attribute", "preferred_username");

    FilterRegistrationBean<MdcUserFilter> registration =
        new FilterRegistrationBean<>(new MdcUserFilter(userNameAttribute));
    registration.addUrlPatterns("/*");
    registration.setOrder(AFTER_SPRING_SECURITY);
    return registration;
  }
}
