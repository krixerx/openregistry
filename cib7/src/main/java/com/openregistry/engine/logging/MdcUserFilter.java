package com.openregistry.engine.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts the caller's user name on every log line of the request as {@code user_id}
 * (docs/logging.md).
 */
public class MdcUserFilter extends OncePerRequestFilter {

  /** Also the field name in OpenObserve. */
  static final String USER_ID = "user_id";

  private final String userNameAttribute;

  public MdcUserFilter(String userNameAttribute) {
    this.userNameAttribute = userNameAttribute;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String userId = resolveUserId(SecurityContextHolder.getContext().getAuthentication());
    if (userId != null) {
      MDC.put(USER_ID, userId);
    }
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(USER_ID);
    }
  }

  private String resolveUserId(Authentication authentication) {
    if (authentication == null
        || !authentication.isAuthenticated()
        || authentication instanceof AnonymousAuthenticationToken) {
      return null;
    }
    if (authentication instanceof JwtAuthenticationToken jwt) {
      Object claim = jwt.getTokenAttributes().get(userNameAttribute);
      if (claim != null) {
        return claim.toString();
      }
    }
    if (authentication.getPrincipal() instanceof OidcUser oidcUser) {
      Object claim = oidcUser.getClaims().get(userNameAttribute);
      if (claim != null) {
        return claim.toString();
      }
    }
    // For a client-credentials token this is the client id.
    return authentication.getName();
  }
}
