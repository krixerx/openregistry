package com.openregistry.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets the back-office roles count only through the back office (docs/security.md §14): the token
 * must be issued to the back-office client and the request must carry the internal ingress's token.
 * Anywhere else a caller with those roles is served with them removed, as the applicant they also
 * are.
 */
public class BackofficeAccessFilter extends OncePerRequestFilter {

  /** Added by the internal ingress only; every public ingress drops it. */
  public static final String INGRESS_HEADER = "X-Backoffice-Ingress";

  /** Request attribute set when the request proved it came through the back office. */
  public static final String THROUGH_BACKOFFICE =
      BackofficeAccessFilter.class.getName() + ".through";

  private final String clientId;
  private final Set<String> roleAuthorities;
  private final byte[] ingressToken;

  public BackofficeAccessFilter(String clientId, Set<String> roles, String ingressToken) {
    this.clientId = clientId;
    this.roleAuthorities = Set.copyOf(roles.stream().map(r -> "ROLE_" + r).toList());
    this.ingressToken = ingressToken.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (!(auth instanceof JwtAuthenticationToken jwt)) {
      chain.doFilter(request, response);
      return;
    }
    if (throughBackoffice(jwt, request)) {
      request.setAttribute(THROUGH_BACKOFFICE, Boolean.TRUE);
    } else {
      List<GrantedAuthority> kept =
          jwt.getAuthorities().stream()
              .filter(a -> !roleAuthorities.contains(a.getAuthority()))
              .map(GrantedAuthority.class::cast)
              .toList();
      if (kept.size() < jwt.getAuthorities().size()) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt.getToken(), kept, jwt.getName()));
        SecurityContextHolder.setContext(context);
      }
    }
    chain.doFilter(request, response);
  }

  private boolean throughBackoffice(JwtAuthenticationToken jwt, HttpServletRequest request) {
    String presented = request.getHeader(INGRESS_HEADER);
    return ingressToken.length > 0
        && clientId.equals(jwt.getToken().getClaimAsString("azp"))
        && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), ingressToken);
  }
}
