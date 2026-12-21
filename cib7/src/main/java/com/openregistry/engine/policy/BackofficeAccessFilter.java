package com.openregistry.engine.policy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Serves a member of a back-office group only through the back office (docs/security.md §14): the
 * token must be issued to the back-office client and the request must carry the internal ingress's
 * token. Any other call by such a member is refused, whatever it asks for.
 */
public class BackofficeAccessFilter extends OncePerRequestFilter {

  /** Added by the internal ingress only; every public ingress drops it. */
  public static final String INGRESS_HEADER = "X-Backoffice-Ingress";

  private static final Logger LOG = LoggerFactory.getLogger(BackofficeAccessFilter.class);

  private final IdentityService identityService;
  private final String clientId;
  private final Set<String> groups;
  private final byte[] ingressToken;

  public BackofficeAccessFilter(
      IdentityService identityService, String clientId, Set<String> groups, String ingressToken) {
    this.identityService = identityService;
    this.clientId = clientId;
    this.groups = Set.copyOf(groups);
    this.ingressToken = ingressToken.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication caller = identityService.getCurrentAuthentication();
    List<String> callerGroups =
        caller == null || caller.getGroupIds() == null ? List.of() : caller.getGroupIds();
    if (Collections.disjoint(callerGroups, groups) || throughBackoffice(request)) {
      chain.doFilter(request, response);
      return;
    }
    LOG.warn(
        "Refused engine call by '{}': a back-office account outside the back office",
        caller.getUserId());
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response
        .getWriter()
        .write(
            "{\"type\":\"BackofficeAccessViolation\","
                + "\"message\":\"This account works only in the back office.\"}");
  }

  private boolean throughBackoffice(HttpServletRequest request) {
    String presented = request.getHeader(INGRESS_HEADER);
    return ingressToken.length > 0
        && clientId.equals(BusinessAccountFilter.authorizedParty())
        && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), ingressToken);
  }
}
