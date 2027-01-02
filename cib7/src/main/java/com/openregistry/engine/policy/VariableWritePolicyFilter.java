package com.openregistry.engine.policy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.form.CamundaFormRef;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.cibseven.bpm.engine.task.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/**
 * Refuses variables and values the form or start does not allow, and closes every other endpoint
 * that writes variables (docs/security.md rule 2, docs/cib7.md).
 */
public class VariableWritePolicyFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(VariableWritePolicyFilter.class);

  private static final ObjectMapper JSON = new ObjectMapper();

  static final String ENGINE_REST = "/engine-rest";

  private static final Pattern NAMED_ENGINE = Pattern.compile("^/engine/[^/]+(/.*)?$");

  static final Pattern TASK_FORM =
      Pattern.compile("^/task/([^/]+)/(complete|submit-form|resolve)$");
  static final Pattern TASK_DRAFT = Pattern.compile("^/task/([^/]+)/localVariables$");
  static final Pattern START_BY_KEY =
      Pattern.compile("^/process-definition/key/([^/]+)(?:/tenant-id/[^/]+)?/(start|submit-form)$");
  static final Pattern START_BY_ID =
      Pattern.compile("^/process-definition/([^/]+)/(start|submit-form)$");

  /** {@code VariableWriteEndpointsTest} fails when the engine has one that is missing here. */
  static final List<Pattern> ADMIN_ONLY =
      List.of(
          Pattern.compile("^/task/[^/]+/(variables|localVariables)(/.*)?$"),
          Pattern.compile("^/task/[^/]+/(bpmnError|bpmnEscalation)$"),
          Pattern.compile(
              "^/process-instance/[^/]+/(variables|modification|modification-async)(/.*)?$"),
          Pattern.compile("^/process-instance/(variables-async|message-async)$"),
          Pattern.compile(
              "^/execution/[^/]+/(localVariables|signal|messageSubscriptions|ad-hoc-activities)(/.*)?$"),
          Pattern.compile("^/(message|signal|condition)$"),
          Pattern.compile("^/(modification|migration)/(execute|executeAsync)$"),
          Pattern.compile("^/process-definition/.+/(restart|restart-async)$"),
          Pattern.compile("^/external-task/[^/]+/(complete|failure|bpmnError)$"),
          Pattern.compile("^/case-(definition|execution|instance)/.+$"));

  private final VariablePolicyRegistry variablePolicyRegistry;
  private final FormSchemaRegistry formSchemaRegistry;
  private final IdentityService identityService;
  private final TaskService taskService;
  private final RepositoryService repositoryService;
  private final String adminGroup;

  public VariableWritePolicyFilter(
      VariablePolicyRegistry variablePolicyRegistry,
      FormSchemaRegistry formSchemaRegistry,
      IdentityService identityService,
      TaskService taskService,
      RepositoryService repositoryService,
      String adminGroup) {
    this.variablePolicyRegistry = variablePolicyRegistry;
    this.formSchemaRegistry = formSchemaRegistry;
    this.identityService = identityService;
    this.taskService = taskService;
    this.repositoryService = repositoryService;
    this.adminGroup = adminGroup;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String method = request.getMethod().toUpperCase(Locale.ROOT);
    String path = enginePath(request);
    if (path == null || method.equals("GET") || method.equals("HEAD") || method.equals("OPTIONS")) {
      chain.doFilter(request, response);
      return;
    }
    if (isAdmin() || request.getAttribute(BusinessAccountFilter.CHECKED) != null) {
      chain.doFilter(request, response);
      return;
    }

    boolean post = method.equals("POST");
    Matcher m;
    if (post && (m = TASK_FORM.matcher(path)).matches()) {
      checkTask(request, response, chain, m.group(1), false);
    } else if (post && (m = TASK_DRAFT.matcher(path)).matches()) {
      checkTask(request, response, chain, m.group(1), true);
    } else if (post && (m = START_BY_KEY.matcher(path)).matches()) {
      checkStart(request, response, chain, m.group(1));
    } else if (post && (m = START_BY_ID.matcher(path)).matches()) {
      checkStart(request, response, chain, definitionKey(m.group(1)));
    } else if (ADMIN_ONLY.stream().anyMatch(p -> p.matcher(path).matches())) {
      deny(
          response,
          HttpServletResponse.SC_FORBIDDEN,
          method + " " + path + " writes process variables and is restricted to administrators");
    } else {
      chain.doFilter(request, response);
    }
  }

  private void checkTask(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain,
      String taskId,
      boolean draft)
      throws IOException, ServletException {
    byte[] body = request.getInputStream().readAllBytes();
    Set<String> written;
    JsonNode values;
    try {
      JsonNode root = parse(body);
      written =
          draft
              ? union(objectKeys(root, "modifications"), stringArray(root, "deletions"))
              : objectKeys(root, "variables");
      values = draft ? null : values(root);
    } catch (InvalidBody e) {
      deny(response, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
      return;
    }
    // An empty completion too, so required values cannot be skipped.
    if (!draft || !written.isEmpty()) {
      Optional<Task> task = task(taskId);
      // A task with a bare formKey gets no allowlist.
      String formId = task.map(Task::getCamundaFormRef).map(CamundaFormRef::getKey).orElse(null);
      String formName = formId == null ? "this task" : formId;
      String processKey = task.map(t -> definitionKey(t.getProcessDefinitionId())).orElse(null);
      Optional<Set<String>> allowed =
          Optional.ofNullable(processKey)
              .flatMap(variablePolicyRegistry::forProcess)
              .flatMap(p -> p.form(formId));
      Optional<String> refused = firstNotIn(written, allowed);
      if (refused.isPresent()) {
        deny(
            response,
            HttpServletResponse.SC_FORBIDDEN,
            "variable '" + refused.get() + "' is not writable from form '" + formName + "'");
        return;
      }
      if (values != null && formId != null) {
        Optional<String> invalid =
            formSchemaRegistry
                .forForm(processKey, formName)
                .flatMap(schema -> firstViolation(schema, values));
        if (invalid.isPresent()) {
          deny(
              response,
              HttpServletResponse.SC_BAD_REQUEST,
              "invalid value for form '" + formName + "': " + invalid.get());
          return;
        }
      }
    }
    chain.doFilter(new CachedBodyRequest(request, body), response);
  }

  private void checkStart(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain,
      String processDefinitionKey)
      throws IOException, ServletException {
    byte[] body = request.getInputStream().readAllBytes();
    Set<String> written;
    JsonNode values;
    try {
      JsonNode root = parse(body);
      // Start instructions can start anywhere and carry variables; the skip flags would bypass our
      // listeners.
      if (isSet(root, "startInstructions")
          || isSet(root, "skipCustomListeners")
          || isSet(root, "skipIoMappings")) {
        deny(
            response,
            HttpServletResponse.SC_FORBIDDEN,
            "startInstructions, skipCustomListeners and skipIoMappings are restricted to"
                + " administrators");
        return;
      }
      // The case number becomes the business key.
      if (!fields(root, "businessKey").isEmpty()
          && Optional.ofNullable(processDefinitionKey)
              .flatMap(variablePolicyRegistry::forProcess)
              .map(VariablePolicy::caseNumber)
              .isPresent()) {
        deny(
            response,
            HttpServletResponse.SC_FORBIDDEN,
            "businessKey is set by the engine (case number) when starting '"
                + processDefinitionKey
                + "'");
        return;
      }
      written = objectKeys(root, "variables");
      values = values(root);
    } catch (InvalidBody e) {
      deny(response, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
      return;
    }
    Optional<Set<String>> allowed =
        Optional.ofNullable(processDefinitionKey)
            .flatMap(variablePolicyRegistry::forProcess)
            .map(VariablePolicy::start);
    Optional<String> refused = firstNotIn(written, allowed);
    if (refused.isPresent()) {
      String name = processDefinitionKey == null ? "this process" : processDefinitionKey;
      deny(
          response,
          HttpServletResponse.SC_FORBIDDEN,
          "variable '" + refused.get() + "' is not writable when starting '" + name + "'");
      return;
    }
    Optional<String> invalid =
        Optional.ofNullable(processDefinitionKey)
            .flatMap(formSchemaRegistry::forStart)
            .flatMap(schema -> firstViolation(schema, values));
    if (invalid.isPresent()) {
      deny(
          response,
          HttpServletResponse.SC_BAD_REQUEST,
          "invalid value when starting '" + processDefinitionKey + "': " + invalid.get());
      return;
    }
    chain.doFilter(new CachedBodyRequest(request, body), response);
  }

  private static Optional<String> firstViolation(Schema schema, JsonNode values) {
    List<String> violations = FormSchemaRegistry.violations(schema, values);
    return violations.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", violations));
  }

  /**
   * Only a {@code Json} variable is parsed, so a list sent as a {@code String} fails its array
   * rule.
   */
  private static JsonNode values(JsonNode root) throws InvalidBody {
    ObjectNode values = JSON.createObjectNode();
    for (JsonNode variables : fields(root, "variables")) {
      Iterator<Map.Entry<String, JsonNode>> it = variables.fields();
      while (it.hasNext()) {
        Map.Entry<String, JsonNode> entry = it.next();
        JsonNode typed = entry.getValue();
        if (!typed.isObject()) {
          throw new InvalidBody("variable '" + entry.getKey() + "' must be a JSON object");
        }
        JsonNode value = typed.path("value");
        if (value.isMissingNode()) {
          value = NullNode.getInstance();
        }
        if (typed.path("type").asText("").equalsIgnoreCase("Json") && value.isTextual()) {
          try {
            value = JSON.readTree(value.asText());
          } catch (JsonProcessingException e) {
            throw new InvalidBody("variable '" + entry.getKey() + "' is not valid JSON");
          }
        }
        values.set(entry.getKey(), value);
      }
    }
    return values;
  }

  private static Optional<String> firstNotIn(Set<String> written, Optional<Set<String>> allowed) {
    Set<String> allowlist = allowed.orElse(Set.of());
    return written.stream().filter(name -> !allowlist.contains(name)).findFirst();
  }

  private boolean isAdmin() {
    Authentication authentication = identityService.getCurrentAuthentication();
    return authentication != null
        && authentication.getGroupIds() != null
        && authentication.getGroupIds().contains(adminGroup);
  }

  private Optional<Task> task(String taskId) {
    try {
      return Optional.ofNullable(
          taskService.createTaskQuery().taskId(taskId).initializeFormKeys().singleResult());
    } catch (ProcessEngineException e) {
      return Optional.empty();
    }
  }

  private String definitionKey(String processDefinitionId) {
    if (processDefinitionId == null) {
      return null;
    }
    try {
      return repositoryService.getProcessDefinition(processDefinitionId).getKey();
    } catch (ProcessEngineException e) {
      return null;
    }
  }

  /**
   * Decoded as JAX-RS decodes it, without {@code /engine/{name}} and trailing slashes; {@code null}
   * outside the REST API.
   */
  static String enginePath(HttpServletRequest request) {
    String uri = request.getRequestURI();
    String contextPath = request.getContextPath();
    if (contextPath != null && uri.startsWith(contextPath)) {
      uri = uri.substring(contextPath.length());
    }
    String path = UriUtils.decode(uri, StandardCharsets.UTF_8);
    if (!path.equals(ENGINE_REST) && !path.startsWith(ENGINE_REST + "/")) {
      return null;
    }
    path = path.substring(ENGINE_REST.length());
    Matcher named = NAMED_ENGINE.matcher(path);
    if (named.matches()) {
      path = named.group(1) == null ? "" : named.group(1);
    }
    while (path.length() > 1 && path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    return path;
  }

  private static JsonNode parse(byte[] body) throws InvalidBody {
    if (new String(body, StandardCharsets.UTF_8).isBlank()) {
      return JSON.createObjectNode();
    }
    try {
      JsonNode root = JSON.readTree(body);
      if (root == null || root.isNull()) {
        return JSON.createObjectNode();
      }
      if (!root.isObject()) {
        throw new InvalidBody("request body must be a JSON object");
      }
      return root;
    } catch (JsonProcessingException e) {
      throw new InvalidBody("request body is not valid JSON");
    } catch (IOException e) {
      throw new InvalidBody("request body could not be read");
    }
  }

  /** Ignores case, so a lenient deserializer cannot read a spelling that was not checked. */
  private static List<JsonNode> fields(JsonNode root, String name) {
    List<JsonNode> values = new ArrayList<>();
    Iterator<Map.Entry<String, JsonNode>> it = root.fields();
    while (it.hasNext()) {
      Map.Entry<String, JsonNode> entry = it.next();
      if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isNull()) {
        values.add(entry.getValue());
      }
    }
    return values;
  }

  private static boolean isSet(JsonNode root, String name) {
    for (JsonNode value : fields(root, name)) {
      boolean unset =
          (value.isBoolean() && !value.asBoolean()) || (value.isArray() && value.isEmpty());
      if (!unset) {
        return true;
      }
    }
    return false;
  }

  private static Set<String> objectKeys(JsonNode root, String name) throws InvalidBody {
    Set<String> keys = new LinkedHashSet<>();
    for (JsonNode value : fields(root, name)) {
      if (!value.isObject()) {
        throw new InvalidBody("'" + name + "' must be a JSON object");
      }
      value.fieldNames().forEachRemaining(keys::add);
    }
    return keys;
  }

  private static Set<String> stringArray(JsonNode root, String name) throws InvalidBody {
    Set<String> values = new LinkedHashSet<>();
    for (JsonNode value : fields(root, name)) {
      if (!value.isArray()) {
        throw new InvalidBody("'" + name + "' must be a JSON array");
      }
      for (JsonNode element : value) {
        values.add(element.asText());
      }
    }
    return values;
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    Set<String> all = new LinkedHashSet<>(a);
    all.addAll(b);
    return all;
  }

  private void deny(HttpServletResponse response, int status, String message) throws IOException {
    Authentication authentication = identityService.getCurrentAuthentication();
    LOG.warn(
        "Refused engine write by '{}': {}",
        authentication == null ? null : authentication.getUserId(),
        message);
    response.setStatus(status);
    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response
        .getWriter()
        .write(
            JSON.writeValueAsString(Map.of("type", "VariablePolicyViolation", "message", message)));
  }

  private static final class InvalidBody extends Exception {
    InvalidBody(String message) {
      super(message);
    }
  }
}
