package com.openregistry.backend.security;

import com.openregistry.backend.errors.SecurityRefusals;
import jakarta.servlet.DispatcherType;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * One filter chain per class of paths: public, internal, JWT, and a last one that denies everything
 * else (docs/security.md rule 5).
 */
@Configuration
public class SecurityConfig {

  public static final String STATISTICS_VIEWER = "statistics-viewer";

  public static final String CIVIL_SERVANT = "civil-servant";

  /** Opens {@code /api/admin/**}, for those who run the deployment. */
  public static final String ADMIN = "openregistry-admin";

  @Value("${app.internal-task-token}")
  private String internalTaskToken;

  @Bean
  @Order(0)
  public SecurityFilterChain publicApiSecurity(HttpSecurity http) throws Exception {
    return http.securityMatcher("/api/public/**")
        .csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .build();
  }

  @Bean
  @Order(1)
  public SecurityFilterChain internalApiSecurity(HttpSecurity http) throws Exception {
    return http.securityMatcher("/api/internal/**")
        .csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .addFilterBefore(
            new InternalTokenAuthenticationFilter(internalTaskToken),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  @Bean
  @Order(2)
  public SecurityFilterChain userApiSecurity(
      HttpSecurity http,
      @Value("${app.backoffice.client-id}") String backofficeClient,
      @Value("${app.backoffice.roles}") Set<String> backofficeRoles,
      @Value("${app.backoffice.ingress-token}") String backofficeIngressToken)
      throws Exception {
    JwtAuthenticationConverter jwtAuthentication = new JwtAuthenticationConverter();
    jwtAuthentication.setJwtGrantedAuthoritiesConverter(new RealmRoleAuthorities());
    AuthenticationEntryPoint unauthorized =
        SecurityRefusals.entryPoint(new BearerTokenAuthenticationEntryPoint());
    AccessDeniedHandler forbidden =
        SecurityRefusals.accessDenied(new BearerTokenAccessDeniedHandler());
    return http.securityMatcher(
            "/api/documents/**",
            "/api/cases/**",
            "/api/forms/**",
            "/api/tasks/**",
            "/api/services/**",
            "/api/notifications/**",
            "/api/review/**",
            "/api/statistics/**",
            "/api/backoffice/**",
            "/api/admin/**")
        .csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .requestMatchers("/api/statistics/**")
                    .hasRole(STATISTICS_VIEWER)
                    .requestMatchers("/api/backoffice/**")
                    .hasRole(CIVIL_SERVANT)
                    .requestMatchers("/api/admin/**")
                    .hasRole(ADMIN)
                    .requestMatchers("/api/review/**")
                    .hasAnyRole(CaseAccessService.REVIEWER_ROLES.toArray(String[]::new))
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(
            exceptions ->
                exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
        .oauth2ResourceServer(
            oauth2 ->
                oauth2
                    .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthentication))
                    .authenticationEntryPoint(unauthorized)
                    .accessDeniedHandler(forbidden))
        .addFilterAfter(
            new BackofficeAccessFilter(backofficeClient, backofficeRoles, backofficeIngressToken),
            BearerTokenAuthenticationFilter.class)
        .build();
  }

  @Bean
  @Order(3)
  public SecurityFilterChain denyEverythingElse(HttpSecurity http) throws Exception {
    return http.csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .anyRequest()
                    .denyAll())
        .exceptionHandling(
            exceptions ->
                exceptions
                    .authenticationEntryPoint(SecurityRefusals.denied())
                    .accessDeniedHandler(SecurityRefusals.deniedHandler()))
        .build();
  }
}
