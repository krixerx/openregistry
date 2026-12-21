package com.openregistry.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Serves a caller with a back-office role only through the back office (docs/security.md §14): the
 * token must be issued to the back-office client and the request must carry the internal ingress's
 * token. Any other request by such a caller is refused, whatever it asks for.
 */
public class BackofficeAccessFilter extends OncePerRequestFilter {

  /** Added by the internal ingress only; every public ingress drops it. */
  public static final String INGRESS_HEADER = "X-Backoffice-Ingress";

  /** Request attribute set when the request proved it came through the back office. */
  public static final String THROUGH_BACKOFFICE =
      BackofficeAccessFilter.class.getName() + ".through";

  private static final Logger log = LoggerFactory.getLogger(BackofficeAccessFilter.class);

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
    boolean through = throughBackoffice(jwt, request);
    if (through) {
      request.setAttribute(THROUGH_BACKOFFICE, Boolean.TRUE);
    }
    if (through
        || jwt.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .noneMatch(roleAuthorities::contains)) {
      chain.doFilter(request, response);
      return;
    }
    log.warn(
        "Refused {} {} by '{}': a back-office account outside the back office",
        request.getMethod(),
        request.getServletPath(),
        jwt.getToken().getClaimAsString("preferred_username"));
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response
        .getWriter()
        .write(
            "{\"code\":\"backoffice_only\","
                + "\"message\":\"This account works only in the back office.\"}");
  }

  private boolean throughBackoffice(JwtAuthenticationToken jwt, HttpServletRequest request) {
    String presented = request.getHeader(INGRESS_HEADER);
    return ingressToken.length > 0
        && clientId.equals(jwt.getToken().getClaimAsString("azp"))
        && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), ingressToken);
  }
}
