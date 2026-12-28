package com.openregistry.engine.policy;

import com.openregistry.engine.AuthorizationBootstrap;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.cibseven.bpm.engine.task.IdentityLinkType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets staff groups count only through the back office (docs/security.md §14). Elsewhere staff are
 * served as the applicant they also are, and one who is no applicant is refused.
 */
public class BackofficeAccessFilter extends OncePerRequestFilter {

  /** Added by the internal ingress only; every public ingress drops it. */
  public static final String INGRESS_HEADER = "X-Backoffice-Ingress";

  private static final Logger LOG = LoggerFactory.getLogger(BackofficeAccessFilter.class);

  private static final Pattern TASK_PATH = Pattern.compile("^/task/([^/]+)(/.*)?$");

  private final IdentityService identityService;
  private final TaskService taskService;
  private final String clientId;
  private final Set<String> groups;
  private final byte[] ingressToken;

  public BackofficeAccessFilter(
      IdentityService identityService,
      TaskService taskService,
      String clientId,
      Set<String> groups,
      String ingressToken) {
    this.identityService = identityService;
    this.taskService = taskService;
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
    if (!callerGroups.contains(AuthorizationBootstrap.APPLICANT_GROUP)) {
      refuse(response, caller, request, "This account works only in the back office.");
      return;
    }
    if (!"GET".equalsIgnoreCase(request.getMethod())
        && backofficeTask(VariableWritePolicyFilter.enginePath(request))) {
      refuse(response, caller, request, "A back-office task is handled only in the back office.");
      return;
    }
    identityService.setAuthentication(
        caller.getUserId(),
        callerGroups.stream().filter(g -> !groups.contains(g)).toList(),
        caller.getTenantIds());
    chain.doFilter(request, response);
  }

  private static void refuse(
      HttpServletResponse response, Authentication caller, HttpServletRequest request, String why)
      throws IOException {
    LOG.warn(
        "Refused {} {} by '{}' outside the back office: {}",
        request.getMethod(),
        VariableWritePolicyFilter.enginePath(request),
        caller.getUserId(),
        why);
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response
        .getWriter()
        .write("{\"type\":\"BackofficeAccessViolation\",\"message\":\"" + why + "\"}");
  }

  /** An assignee keeps a personal right on a task, so removing the group is not enough. */
  private boolean backofficeTask(String path) {
    Matcher m = TASK_PATH.matcher(path == null ? "" : path);
    if (!m.matches()) {
      return false;
    }
    try {
      return taskService.getIdentityLinksForTask(m.group(1)).stream()
          .anyMatch(
              link ->
                  IdentityLinkType.CANDIDATE.equals(link.getType())
                      && groups.contains(link.getGroupId()));
    } catch (ProcessEngineException e) {
      return false;
    }
  }

  private boolean throughBackoffice(HttpServletRequest request) {
    String presented = request.getHeader(INGRESS_HEADER);
    return ingressToken.length > 0
        && clientId.equals(BusinessAccountFilter.authorizedParty())
        && presented != null
        && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), ingressToken);
  }
}
