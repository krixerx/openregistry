package com.openregistry.engine.policy;

import com.openregistry.engine.owner.CaseOwner;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.model.bpmn.BpmnModelInstance;
import org.cibseven.bpm.model.bpmn.instance.cibseven.CamundaField;
import org.cibseven.bpm.model.bpmn.instance.cibseven.CamundaTaskListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Limits the backend's service account to the engine calls the backend makes (docs/security.md §2):
 * a fixed list of methods and paths, and for the writes among them the variables, grants and start
 * variables it may send. A member of the business group whose token was not issued to the business
 * client is refused outright, so a person put in that group by mistake gains nothing.
 */
public class BusinessAccountFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(BusinessAccountFilter.class);

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Set on a request this filter allowed, so {@link VariableWritePolicyFilter} lets it pass. */
  static final String CHECKED = BusinessAccountFilter.class.getName() + ".checked";

  /** Written by the backend on every case: account linking and the payment callback. */
  static final Set<String> CORE_VARIABLES =
      Set.of("initiator", "sendBackReason", "paymentReceived", "paymentReference", "paidAmount");

  /** The {@code ConsentPartiesListener} fields that name variables the backend writes. */
  private static final Set<String> CONSENT_FIELDS =
      Set.of("confirmationsVariable", "rejectedVariable", "sentVariable");

  private static final String CONSENT_LISTENER =
      "com.openregistry.engine.consent.ConsentPartiesListener";

  private static final Pattern INSTANCE_VARIABLE =
      Pattern.compile("^/process-instance/([^/]+)/variables/([^/]+)$");
  private static final Pattern START = Pattern.compile("^/process-definition/key/([^/]+)/start$");

  private record Route(String method, Pattern path) {
    boolean matches(String method, String path) {
      return this.method.equals(method) && this.path.matcher(path).matches();
    }
  }

  private static final List<Route> PLAIN =
      List.of(
          new Route("GET", Pattern.compile("^/process-definition$")),
          new Route("GET", Pattern.compile("^/process-definition/[^/]+(/xml)?$")),
          new Route("GET", Pattern.compile("^/deployment/[^/]+/resources(/[^/]+/data)?$")),
          new Route("GET", Pattern.compile("^/incident$")),
          new Route("GET", Pattern.compile("^/process-instance/[^/]+$")),
          new Route("POST", Pattern.compile("^/process-instance$")),
          new Route("GET", INSTANCE_VARIABLE),
          new Route("DELETE", Pattern.compile("^/process-instance/[^/]+$")),
          new Route("GET", Pattern.compile("^/authorization/count$")),
          new Route("POST", Pattern.compile("^/task$")),
          new Route("POST", Pattern.compile("^/task/[^/]+/assignee$")));

  private final IdentityService identityService;
  private final RuntimeService runtimeService;
  private final RepositoryService repositoryService;
  private final String group;
  private final String clientId;
  private final Map<String, Set<String>> consentVariables = new ConcurrentHashMap<>();

  public BusinessAccountFilter(
      IdentityService identityService,
      RuntimeService runtimeService,
      RepositoryService repositoryService,
      String group,
      String clientId) {
    this.identityService = identityService;
    this.runtimeService = runtimeService;
    this.repositoryService = repositoryService;
    this.group = group;
    this.clientId = clientId;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = VariableWritePolicyFilter.enginePath(request);
    Authentication caller = identityService.getCurrentAuthentication();
    if (path == null
        || caller == null
        || caller.getGroupIds() == null
        || !caller.getGroupIds().contains(group)) {
      chain.doFilter(request, response);
      return;
    }
    if (!clientId.equals(authorizedParty())) {
      deny(response, caller, "the " + group + " group is reserved for the backend's account");
      return;
    }
    String method = request.getMethod().toUpperCase(Locale.ROOT);
    byte[] body = request.getInputStream().readAllBytes();
    String refusal;
    try {
      refusal = refusal(method, path, body);
    } catch (JacksonException e) {
      refusal = "request body is not valid JSON";
    }
    if (refusal != null) {
      deny(response, caller, refusal);
      return;
    }
    request.setAttribute(CHECKED, Boolean.TRUE);
    chain.doFilter(new CachedBodyRequest(request, body), response);
  }

  /** Why the call is refused, or {@code null} when it is one the backend makes. */
  private String refusal(String method, String path, byte[] body) {
    if (PLAIN.stream().anyMatch(route -> route.matches(method, path))) {
      return null;
    }
    Matcher m;
    if (method.equals("PUT") && (m = INSTANCE_VARIABLE.matcher(path)).matches()) {
      return notAllowed(m.group(1), Set.of(m.group(2)));
    }
    JsonNode root = body.length == 0 ? JSON.createObjectNode() : JSON.readTree(body);
    if (!root.isObject()) {
      return "request body must be a JSON object";
    }
    if (method.equals("POST") && path.equals("/message")) {
      return messageRefusal(root);
    }
    if (method.equals("POST") && START.matcher(path).matches()) {
      String extra = firstOther(root, Set.of("variables"));
      if (extra != null) {
        return "a start may not set '" + extra + "'";
      }
      String name = firstOther(root.path("variables"), Set.copyOf(CaseOwner.VARIABLES));
      return name == null ? null : "a start may not write variable '" + name + "'";
    }
    if (method.equals("POST") && path.equals("/authorization/create")) {
      return grantRefusal(root);
    }
    return method + " " + path + " is not an engine call the backend makes";
  }

  private String messageRefusal(JsonNode root) {
    String extra =
        firstOther(
            root,
            Set.of("messageName", "processInstanceId", "localCorrelationKeys", "processVariables"));
    if (extra != null) {
      return "a message may not carry '" + extra + "'";
    }
    String instance = root.path("processInstanceId").asString("");
    if (instance.isBlank()) {
      return "a message must name its process instance";
    }
    Set<String> names = new HashSet<>();
    root.path("processVariables").propertyNames().forEach(names::add);
    return notAllowed(instance, names);
  }

  /** Only a user's READ on one running case or one case history. */
  private static String grantRefusal(JsonNode root) {
    String extra =
        firstOther(root, Set.of("type", "permissions", "userId", "resourceType", "resourceId"));
    if (extra != null) {
      return "a grant may not set '" + extra + "'";
    }
    JsonNode permissions = root.path("permissions");
    String resourceId = root.path("resourceId").asString("");
    int resourceType = root.path("resourceType").asInt(-1);
    boolean narrow =
        root.path("type").asInt(-1) == 1
            && permissions.isArray()
            && permissions.size() == 1
            && permissions.get(0).asString("").equals("READ")
            && !root.path("userId").asString("").isBlank()
            && (resourceType == 8 || resourceType == 20)
            && !resourceId.isBlank()
            && !resourceId.contains("*");
    return narrow ? null : "only a user's READ grant on one case may be created";
  }

  /**
   * The first name not in the instance's writable set; an unknown instance is left to the engine.
   */
  private String notAllowed(String processInstanceId, Set<String> names) {
    ProcessInstance instance;
    try {
      instance =
          runtimeService
              .createProcessInstanceQuery()
              .processInstanceId(processInstanceId)
              .singleResult();
    } catch (ProcessEngineException e) {
      instance = null;
    }
    if (instance == null) {
      return null;
    }
    Set<String> consent =
        consentVariables.computeIfAbsent(
            instance.getProcessDefinitionId(), this::consentVariablesOf);
    return names.stream()
        .filter(name -> !CORE_VARIABLES.contains(name) && !consent.contains(name))
        .findFirst()
        .map(name -> "variable '" + name + "' is not written by the backend")
        .orElse(null);
  }

  private Set<String> consentVariablesOf(String processDefinitionId) {
    BpmnModelInstance model = repositoryService.getBpmnModelInstance(processDefinitionId);
    Set<String> names = new HashSet<>();
    for (CamundaTaskListener listener : model.getModelElementsByType(CamundaTaskListener.class)) {
      if (!CONSENT_LISTENER.equals(listener.getCamundaClass())) {
        continue;
      }
      for (CamundaField field : listener.getCamundaFields()) {
        if (CONSENT_FIELDS.contains(field.getCamundaName())
            && field.getCamundaStringValue() != null) {
          names.add(field.getCamundaStringValue());
        }
      }
    }
    return Set.copyOf(names);
  }

  /** The first field of {@code node} not spelled exactly as one in {@code allowed}. */
  private static String firstOther(JsonNode node, Set<String> allowed) {
    for (String name : node.propertyNames()) {
      if (!allowed.contains(name)) {
        return name;
      }
    }
    return null;
  }

  private static String authorizedParty() {
    org.springframework.security.core.Authentication authentication =
        SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null) {
      return null;
    }
    Object token =
        authentication.getPrincipal() instanceof Jwt
            ? authentication.getPrincipal()
            : authentication.getCredentials();
    return token instanceof Jwt jwt ? jwt.getClaimAsString("azp") : null;
  }

  private static void deny(HttpServletResponse response, Authentication caller, String message)
      throws IOException {
    LOG.warn("Refused engine call by '{}': {}", caller.getUserId(), message);
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response
        .getWriter()
        .write(
            JSON.writeValueAsString(
                Map.of("type", "BusinessAccountViolation", "message", message)));
  }
}
