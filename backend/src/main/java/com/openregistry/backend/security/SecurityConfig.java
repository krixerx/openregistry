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
 * One Spring Security chain per endpoint class (docs/security.md rule 5), selected by path prefix
 * so that the class of an endpoint is visible in its URL:
 *
 * <ol>
 *   <li><b>Public</b> (@Order(0)) — {@code /api/public/**}. Unauthenticated; either the capability
 *       token in the URL is the credential, or the endpoint serves reference data that holds no
 *       personal data (the vehicle catalog).
 *   <li><b>Internal</b> (@Order(1)) — {@code /api/internal/**}, called only by the engine through
 *       directly, with the shared {@code X-Internal-Token}. No JWT because the caller is the
 *       engine, not a logged-in user. The ingress never routes this prefix.
 *   <li><b>JWT</b> (@Order(2)) — {@code /api/documents/**}, {@code /api/cases/**}, {@code
 *       /api/forms/**}, {@code /api/tasks/**}, {@code /api/services/**}, {@code
 *       /api/notifications/**}, {@code /api/review/**}, {@code /api/statistics/**}, {@code
 *       /api/backoffice/**} and {@code /api/admin/**}, called by the SPA, the mobile app and MCP
 *       with the user's Keycloak Bearer. Validation (signature via the internal JWKS URL, issuer
 *       string-compare against the public URL, {@code openregistry-rest-api} audience) is
 *       configured entirely through {@code spring.security.oauth2.resourceserver.jwt.*}. Statistics
 *       additionally need the {@code statistics-viewer} realm role, and the reviewers' case list
 *       the {@code civil-servant} or {@code openregistry-admin} one, the back-office the {@code
 *       civil-servant} one and the admin pages the {@code openregistry-admin} one, mapped from the
 *       token by {@link RealmRoleAuthorities}.
 *   <li><b>Deny</b> (@Order(3)) — everything else. A new controller outside the three prefixes is
 *       rejected until someone decides which class it belongs to, instead of being silently open.
 *       Error dispatches are let through so a 400/404 from a matched chain keeps its status.
 * </ol>
 */
@Configuration
public class SecurityConfig {

  /** Realm role that opens the statistics page; mapped onto the civil-servant group. */
  public static final String STATISTICS_VIEWER = "statistics-viewer";

  /** Realm role that opens the back-office person screens and the assisted start. */
  public static final String CIVIL_SERVANT = "civil-servant";

  /** Realm role of the people running the deployment; opens {@code /api/admin/**}. */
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
