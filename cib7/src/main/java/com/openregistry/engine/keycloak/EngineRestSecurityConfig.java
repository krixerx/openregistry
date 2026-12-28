package com.openregistry.engine.keycloak;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Denies the {@code /engine-rest} paths the security starter leaves open, such as {@code
 * /identity/verify}, which would check anyone's password guesses.
 */
@Configuration
public class EngineRestSecurityConfig {

  @Bean
  @Order(3)
  public SecurityFilterChain engineRestWhitelistDenied(HttpSecurity http) throws Exception {
    return http.securityMatcher(pathPattern("/engine-rest/**"))
        .authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
        .build();
  }
}
