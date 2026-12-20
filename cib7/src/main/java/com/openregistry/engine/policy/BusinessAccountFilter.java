package com.openregistry.engine.policy;

import com.openregistry.engine.owner.CaseOwner;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.IdentityLink;
import org.cibseven.bpm.engine.task.IdentityLinkType;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.model.bpmn.BpmnModelInstance;
import org.cibseven.bpm.model.bpmn.instance.cibseven.CamundaField;
import org.cibseven.bpm.model.bpmn.instance.cibseven.CamundaTaskListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Limits the backend's service account to the engine calls the backend makes (docs/security.md §1):
 * a fixed list of methods and paths, and for the writes among them the variables, grants and start
 * variables it may send. A member of the business group whose token was not issued to the business
 * client is refused outright, so a person put in that group by mistake gains nothing.
 */
public class BusinessAccountFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(BusinessAccountFilter.class);

  private static final JsonMapper JSON =
      JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

  /** Set on a request this filter allowed, so {@link VariableWritePolicyFilter} lets it pass. */
  static final String CHECKED = BusinessAccountFilter.class.getName() + ".checked";

  /** Set one by one: the owner when an account is linked, the reason when a party rejects. */
  private static final Set<String> PUT_VARIABLES = Set.of("initiator", "sendBackReason");

  /** Sent with a message: the payment callback's facts. */
  private static final Set<String> MESSAGE_VARIABLES =
      Set.of("paymentReceived", "paymentReference", "paidAmount");

  /** The {@code ConsentPartiesListener} fields naming variables the backend sets one by one. */
  private static final Set<String> CONSENT_PUT_FIELDS =
      Set.of("confirmationsVariable", "rejectedVariable");

  /** The {@code ConsentPartiesListener} field naming the variable the send message carries. */
  private static final String CONSENT_MESSAGE_FIELD = "sentVariable";

  /** A case owner without an account; only such an owner or task is handed to an account. */
  private static final String PERSON = "person:";

  private static final String CONSENT_LISTENER =
      "com.openregistry.engine.consent.ConsentPartiesListener";

  private static final Pattern INSTANCE_VARIABLE =
      Pattern.compile("^/process-instance/([^/]+)/variables/([^/]+)$");
  private static final Pattern START = Pattern.compile("^/process-definition/key/([^/]+)/start$");
  private static final Pattern TASK_ASSIGNEE = Pattern.compile("^/task/([^/]+)/assignee$");
  private static final Pattern TASK_CLAIM = Pattern.compile("^/task/([^/]+)/claim$");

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
          new Route("POST", Pattern.compile("^/task$")));

  private final IdentityService identityService;
  private final RuntimeService runtimeService;
  private final RepositoryService repositoryService;
  private final TaskService taskService;
  private final String group;
  private final String clientId;
  private final Set<String> reviewerGroups;
  private final Map<String, Map<String, String>> consentVariables = new ConcurrentHashMap<>();

  public BusinessAccountFilter(
      IdentityService identityService,
      RuntimeService runtimeService,
      RepositoryService repositoryService,
      TaskService taskService,
      String group,
      String clientId,
      Set<String> reviewerGroups) {
    this.identityService = identityService;
    this.runtimeService = runtimeService;
    this.repositoryService = repositoryService;
    this.taskService = taskService;
    this.group = group;
    this.clientId = clientId;
    this.reviewerGroups = Set.copyOf(reviewerGroups);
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
      return putRefusal(m.group(1), m.group(2));
    }
    boolean post = method.equals("POST");
    boolean withBody =
        post
            && (path.equals("/message")
                || START.matcher(path).matches()
                || path.equals("/authorization/create")
                || TASK_ASSIGNEE.matcher(path).matches()
                || TASK_CLAIM.matcher(path).matches());
    if (!withBody) {
      return method + " " + path + " is not an engine call the backend makes";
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
    if (method.equals("POST") && (m = TASK_ASSIGNEE.matcher(path)).matches()) {
      return assigneeRefusal(m.group(1), root);
    }
    if (method.equals("POST") && (m = TASK_CLAIM.matcher(path)).matches()) {
      return claimRefusal(m.group(1), root);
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
    Optional<ProcessInstance> found = instance(instance);
    if (found.isEmpty()) {
      return null;
    }
    String sent = consentVariables(found.get()).get(CONSENT_MESSAGE_FIELD);
    for (String name : root.path("processVariables").propertyNames()) {
      if (!MESSAGE_VARIABLES.contains(name) && !name.equals(sent)) {
        return "variable '" + name + "' is not written by the backend";
      }
    }
    return null;
  }

  /** The owner may only move from a person without an account to an account. */
  private String putRefusal(String processInstanceId, String name) {
    Optional<ProcessInstance> found = instance(processInstanceId);
    if (found.isEmpty()) {
      return null;
    }
    Map<String, String> consent = consentVariables(found.get());
    boolean consentPut =
        CONSENT_PUT_FIELDS.stream().anyMatch(field -> name.equals(consent.get(field)));
    if (!PUT_VARIABLES.contains(name) && !consentPut) {
      return "variable '" + name + "' is not written by the backend";
    }
    if (name.equals("initiator")
        && !(runtimeService.getVariable(processInstanceId, "initiator") instanceof String owner
            && owner.startsWith(PERSON))) {
      return "only a person's case may be given an owner";
    }
    return null;
  }

  /**
   * Automatic assignment: an unassigned task goes to a member of one of its reviewer candidate
   * groups. The engine's claim refuses a task someone took in the meantime.
   */
  private String claimRefusal(String taskId, JsonNode root) {
    String extra = firstOther(root, Set.of("userId"));
    String userId = root.path("userId").asString("");
    if (extra != null || userId.isBlank() || userId.contains("*")) {
      return "a task may only be claimed for one user";
    }
    Task task;
    try {
      task = taskService.createTaskQuery().taskId(taskId).singleResult();
    } catch (ProcessEngineException e) {
      task = null;
    }
    if (task == null) {
      return null;
    }
    if (task.getAssignee() != null) {
      return "only an unassigned task may be claimed";
    }
    List<IdentityLink> links;
    try {
      links = taskService.getIdentityLinksForTask(taskId);
    } catch (ProcessEngineException e) {
      return "the task's candidate groups could not be read";
    }
    Set<String> groups = new HashSet<>();
    for (IdentityLink link : links) {
      if (IdentityLinkType.CANDIDATE.equals(link.getType())
          && link.getGroupId() != null
          && reviewerGroups.contains(link.getGroupId())) {
        groups.add(link.getGroupId());
      }
    }
    return groups.stream().anyMatch(group -> isMember(userId, group))
        ? null
        : "a task may only be claimed for a member of its reviewer group";
  }

  /** Asked without the caller's authentication, so the account needs no grant on users. */
  private boolean isMember(String userId, String group) {
    Authentication caller = identityService.getCurrentAuthentication();
    identityService.clearAuthentication();
    try {
      return identityService.createUserQuery().userId(userId).memberOfGroup(group).count() > 0;
    } finally {
      identityService.setAuthentication(caller);
    }
  }

  /** Only a task waiting for a person without an account may be handed to an account. */
  private String assigneeRefusal(String taskId, JsonNode root) {
    String extra = firstOther(root, Set.of("userId"));
    String userId = root.path("userId").asString("");
    if (extra != null || userId.isBlank() || userId.contains("*")) {
      return "a task may only be assigned to one user";
    }
    Task task;
    try {
      task = taskService.createTaskQuery().taskId(taskId).singleResult();
    } catch (ProcessEngineException e) {
      task = null;
    }
    if (task == null) {
      return null;
    }
    return task.getAssignee() != null && task.getAssignee().startsWith(PERSON)
        ? null
        : "only a person's task may be assigned";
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
            && !root.path("userId").asString("").contains("*")
            && (resourceType == 8 || resourceType == 20)
            && !resourceId.isBlank()
            && !resourceId.contains("*");
    return narrow ? null : "only a user's READ grant on one case may be created";
  }

  /** The running instance; an unknown one is left to the engine, which answers 404. */
  private Optional<ProcessInstance> instance(String processInstanceId) {
    try {
      return Optional.ofNullable(
          runtimeService
              .createProcessInstanceQuery()
              .processInstanceId(processInstanceId)
              .singleResult());
    } catch (ProcessEngineException e) {
      return Optional.empty();
    }
  }

  /** The case's {@code ConsentPartiesListener} fields, by field name. */
  private Map<String, String> consentVariables(ProcessInstance instance) {
    return consentVariables.computeIfAbsent(
        instance.getProcessDefinitionId(), this::consentVariablesOf);
  }

  private Map<String, String> consentVariablesOf(String processDefinitionId) {
    BpmnModelInstance model = repositoryService.getBpmnModelInstance(processDefinitionId);
    Map<String, String> names = new HashMap<>();
    for (CamundaTaskListener listener : model.getModelElementsByType(CamundaTaskListener.class)) {
      if (!CONSENT_LISTENER.equals(listener.getCamundaClass())) {
        continue;
      }
      for (CamundaField field : listener.getCamundaFields()) {
        if (field.getCamundaStringValue() != null) {
          names.put(field.getCamundaName(), field.getCamundaStringValue());
        }
      }
    }
    return Map.copyOf(names);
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
