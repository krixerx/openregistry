package com.openregistry.backend.accounts;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Hands the {@code personal_code} claim, which only a Keycloak administrator can set, to {@link
 * AccountLinker}. A failure never fails the request.
 */
public class AccountLinkFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(AccountLinkFilter.class);

  public static final String CLAIM = "personal_code";

  private final AccountLinker accountLinker;

  public AccountLinkFilter(AccountLinker accountLinker) {
    this.accountLinker = accountLinker;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth instanceof JwtAuthenticationToken jwt) {
      String code = jwt.getToken().getClaimAsString(CLAIM);
      if (code != null) {
        try {
          accountLinker.signedIn(code, jwt.getToken().getClaimAsString("preferred_username"));
        } catch (RuntimeException e) {
          log.error("Account linking failed ({})", e.getClass().getSimpleName());
        }
      }
    }
    chain.doFilter(request, response);
  }
}
