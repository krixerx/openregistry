package com.openregistry.documents.config;

import com.openregistry.documents.errors.Problems;
import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.json.JsonMapper;

/** Which caller may use which call. What is not listed is refused. */
@Configuration
public class SecurityConfig {

  private static final Logger LOG = LoggerFactory.getLogger(SecurityConfig.class);

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http, CallerTokens tokens, JsonMapper jsonMapper) {
    return http.csrf(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(new CallerTokenFilter(tokens), AuthorizationFilter.class)
        .authorizeHttpRequests(
            requests ->
                requests
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/actuator/health/**")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/v1/documents", "/v1/uploads/file")
                    .hasAnyRole(Caller.ENGINE.name(), Caller.BACKEND.name())
                    .requestMatchers("/v1/**")
                    .hasRole(Caller.BACKEND.name())
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            refusals ->
                refusals
                    .authenticationEntryPoint(
                        (request, response, e) -> {
                          LOG.warn(
                              "Refused {} {}: no known token",
                              request.getMethod(),
                              request.getRequestURI());
                          Problems.write(
                              response,
                              jsonMapper,
                              HttpStatus.UNAUTHORIZED,
                              "unauthorized",
                              "A known caller token is required.");
                        })
                    .accessDeniedHandler(
                        (request, response, e) -> {
                          LOG.warn(
                              "Refused {} {} to {}",
                              request.getMethod(),
                              request.getRequestURI(),
                              request.getUserPrincipal() == null
                                  ? "nobody"
                                  : request.getUserPrincipal().getName());
                          Problems.write(
                              response,
                              jsonMapper,
                              HttpStatus.FORBIDDEN,
                              "forbidden",
                              "This caller may not use this call.");
                        }))
        .build();
  }
}
