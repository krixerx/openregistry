package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.openregistry.engine.RepoPaths;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.runtime.ActivityInstance;
import org.cibseven.bpm.engine.runtime.Job;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.spin.Spin;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Runs every service's flow scenarios on the pack's deployed processes (docs/service-files.md,
 * "Service examples"): how a case moves through its process is pack data, tested with the pack.
 *
 * <p>A service README may have a {@code ## Flow scenarios} section with one {@code ### Scenario:
 * <name>} per case, each a {@code json} code block: {@code start} (the start variables) and an
 * ordered list of {@code steps}, each one of
 *
 * <ul>
 *   <li>{@code {"expectTask": "<task id>"}}: that user task is open;
 *   <li>{@code {"complete": "<task id>", "variables": {...}}}: completes it, an object or a list
 *       becoming a Spin JSON variable as the engine stores the forms' Json values; with {@code
 *       "record": {...}} the form's application went to the case record, so the stub answers the
 *       case record's {@code facts_} function with that object and the job that loads the facts
 *       runs right after the completion;
 *   <li>{@code {"expectVariables": {...}}}: the case's variables have these values (once the case
 *       has ended, its process-scope variables in history, 3.2);
 *   <li>{@code {"expectWaitingAt": "<activity id>"}}: the case waits there, at a user task, a
 *       receive task or an asynchronous step;
 *   <li>{@code {"runJobs": true}} (platform API 3.2): runs every due job of the case, again and
 *       again until none is left, so the case passes its asynchronous steps and connector calls; a
 *       timer that is not due stays;
 *   <li>{@code {"fireTimer": "<activity id>"}} (3.2): fires that timer now, due or not;
 *   <li>{@code {"message": "<message name>", "variables": {...}}}: correlates that message to the
 *       case with those variables, as the backend does for a payment or a signature;
 *   <li>{@code {"expectCalls": {"<METHOD> <path>": n}}} (3.2): the case's connectors made that many
 *       calls to the path so far, a request's query being part of the key ({@code "<METHOD>
 *       <path>?<raw query>"}, matched exactly); a key ending in {@code *} counts every call whose
 *       {@code "<METHOD> <path>"} starts with the rest (3.2);
 *   <li>{@code {"expectEnded": "<end event id>"}} (3.2): the case has ended at that end event.
 * </ul>
 *
 * The job executor is off, so without {@code runJobs} the case stops at the first asynchronous
 * step. Connectors call a stub on loopback, never a real system: {@code patchbayBaseUrl}, {@code
 * backendBaseUrl} and {@code registryBaseUrl} point at it. It answers {@code pdf-render} with a
 * small PDF, {@code mail-send} and {@code documents/server-upload} with an id, a registry {@code
 * POST /rpc/upsert_<entity>} (3.2) with its own body, {@code POST /rpc/issue_certificate} with a
 * fixed token and date and the number it was sent, and every other call 404 (a registry lookup
 * finds nobody), unless the scenario's {@code "http": {"<METHOD> <path>": {"status": 200, "body":
 * {...}}}} says otherwise; the key carries the raw query when the request has one, so two calls
 * differing only in the query answer differently, and a key ending in {@code *} answers every call
 * that starts with the rest and has no key of its own. A start or a {@code complete} step may carry
 * {@code "as": {"id", "firstName", "lastName", "email"}}: the case is started or the task completed
 * as that user (created in the engine's identity tables), so the identity and {@code completedBy}
 * listeners see a user.
 */
@Tag("pack")
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class FlowScenariosTest {

  private static final Path ENGINE = RepoPaths.ENGINE;
  private static final Path SPECS = RepoPaths.SPECS;
  private static final String PREFIX = "Scenario: ";
  private static final ObjectMapper JSON = new ObjectMapper();

  /** "%PDF-1.4\n", the stub's rendered document. */
  private static final String PDF_BASE64 = "JVBERi0xLjQK";

  private static final int MAX_JOB_RUNS = 200;

  /**
   * What the stub answers per "METHOD path[?raw query]" in the running scenario; set per scenario.
   */
  private static volatile JsonNode answers = JSON.createObjectNode();

  /** The calls the stub received in the running scenario, as "METHOD path[?raw query]". */
  private static final List<String> CALLS = new CopyOnWriteArrayList<>();

  private static final HttpServer STUB = stub();

  @DynamicPropertySource
  static void outbound(DynamicPropertyRegistry registry) {
    String base = "http://127.0.0.1:" + STUB.getAddress().getPort();
    registry.add("PATCHBAY_URL", () -> base);
    registry.add("BACKEND_URL", () -> base);
    registry.add("REGISTRY_URL", () -> base);
  }

  @AfterAll
  static void stopStub() {
    STUB.stop(0);
  }

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;

  @Autowired private JdbcTemplate jdbc;

  @Test
  void everyServiceMovesAsItsSpecsScenariosSay() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path readme : readmes()) {
      String service = readme.getParent().getFileName().toString();
      String md = Files.readString(readme);
      for (String heading : SpecTables.headingsStartingWith(md, PREFIX)) {
        String at = service + " (" + heading + ")";
        try {
          JsonNode scenario = JSON.readTree(SpecTables.codeBlock(md, heading).orElse(""));
          run(at, processKey(service), scenario, problems);
        } catch (IOException e) {
          problems.add(at + ": the scenario is no JSON (" + e.getMessage() + ")");
        } catch (RuntimeException e) {
          problems.add(at + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
      }
    }
    assertEquals(List.of(), problems);
  }

  /**
   * The flow patterns of the service-builder (§ 5) on a fixture process
   * (src/test/resources/flow-patterns): a timer catch event whose duration is a variable, a
   * sequential multi-instance subprocess whose per-item connector outputs stay local, and the "not
   * found" flag of a registry read.
   */
  @Test
  void theFlowPatternsRunWithJobsAndTimers() throws IOException {
    engine
        .getRepositoryService()
        .createDeployment()
        .name("flow-patterns")
        .addClasspathResource("flow-patterns/flow-patterns.bpmn")
        .deploy();
    String md = Files.readString(Path.of("src/test/resources/flow-patterns/scenarios.md"));
    List<String> problems = new ArrayList<>();
    List<String> headings = SpecTables.headingsStartingWith(md, PREFIX);
    assertEquals(4, headings.size(), headings.toString());
    for (String heading : headings) {
      JsonNode scenario = JSON.readTree(SpecTables.codeBlock(md, heading).orElseThrow());
      run(
          "flow-patterns (" + heading + ")",
          scenario.path("process").asText("flowPatterns"),
          scenario,
          problems);
    }
    assertEquals(List.of(), problems);
  }

  /**
   * A scenario that expects what the case does not do is reported, so the harness really checks.
   */
  @Test
  void aWrongExpectationIsReported() throws IOException {
    engine
        .getRepositoryService()
        .createDeployment()
        .name("flow-patterns-negative")
        .addClasspathResource("flow-patterns/flow-patterns.bpmn")
        .deploy();
    List<String> problems = new ArrayList<>();
    run(
        "negative",
        "flowPatterns",
        JSON.readTree(
            """
            {"start": {"waitFor": "PT1H", "items": [{"name": "a"}], "personCode": "1"},
             "steps": [{"runJobs": true}, {"expectWaitingAt": "Task_Done"},
                       {"fireTimer": "Timer_Nowhere"}]}"""),
        problems);
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("does not wait at Task_Done"), problems.toString());
    problems.clear();
    run(
        "negative",
        "flowPatterns",
        JSON.readTree(
            """
            {"start": {"waitFor": "PT1H", "items": [{"name": "a"}], "personCode": "1"},
             "steps": [{"fireTimer": "Timer_Nowhere"}]}"""),
        problems);
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("no timer at Timer_Nowhere"), problems.toString());
  }

  private void run(String at, String processKey, JsonNode scenario, List<String> problems) {
    answers =
        scenario.path("http").isObject()
            ? scenario.path("http").deepCopy()
            : JSON.createObjectNode();
    CALLS.clear();
    ProcessInstance pi;
    as(scenario.path("as"));
    try {
      pi =
          engine
              .getRuntimeService()
              .startProcessInstanceByKey(processKey, variables(scenario.path("start")));
    } finally {
      engine.getIdentityService().clearAuthentication();
    }
    int n = 0;
    for (JsonNode step : scenario.path("steps")) {
      n++;
      String where = at + " step " + n;
      if (step.has("expectTask")) {
        String id = step.get("expectTask").asText();
        if (openTask(pi, id) == null) {
          problems.add(where + ": no open task " + id);
          return;
        }
      } else if (step.has("complete")) {
        String id = step.get("complete").asText();
        Task task = openTask(pi, id);
        if (task == null) {
          problems.add(where + ": no open task " + id + " to complete");
          return;
        }
        Map<String, String> facts = step.has("record") ? factsTasks(pi) : Map.of();
        if (step.has("record")) {
          if (facts.isEmpty()) {
            problems.add(where + ": a record step, but no task of the process loads facts");
            return;
          }
          for (String function : facts.values()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) answers)
                .putObject("POST /rpc/" + function)
                .put("status", 200)
                .set("body", step.get("record"));
          }
        }
        as(step.path("as"));
        try {
          engine.getTaskService().complete(task.getId(), variables(step.path("variables")));
        } finally {
          engine.getIdentityService().clearAuthentication();
        }
        String failed = runJobsAt(pi, facts.keySet());
        if (failed != null) {
          problems.add(where + ": " + failed);
          return;
        }
      } else if (step.has("expectVariables")) {
        Map<String, Object> actual = processVariables(pi.getId());
        step.get("expectVariables")
            .fields()
            .forEachRemaining(
                e -> {
                  Object value = actual.get(e.getKey());
                  if (!same(e.getValue(), value)) {
                    problems.add(
                        where + ": " + e.getKey() + " is " + value + ", expected " + e.getValue());
                  }
                });
      } else if (step.has("expectWaitingAt")) {
        String id = step.get("expectWaitingAt").asText();
        ActivityInstance tree = engine.getRuntimeService().getActivityInstance(pi.getId());
        if (tree == null
            || (tree.getActivityInstances(id).length == 0
                && tree.getTransitionInstances(id).length == 0)) {
          problems.add(where + ": the case does not wait at " + id);
          return;
        }
      } else if (step.has("runJobs")) {
        String failed = runJobs(pi);
        if (failed != null) {
          problems.add(where + ": " + failed);
          return;
        }
      } else if (step.has("message")) {
        String name = step.get("message").asText();
        try {
          engine
              .getRuntimeService()
              .createMessageCorrelation(name)
              .processInstanceId(pi.getId())
              .setVariables(variables(step.path("variables")))
              .correlate();
        } catch (RuntimeException e) {
          problems.add(where + ": the message " + name + " failed: " + e.getMessage());
          return;
        }
      } else if (step.has("fireTimer")) {
        String id = step.get("fireTimer").asText();
        List<Job> timers =
            engine
                .getManagementService()
                .createJobQuery()
                .processInstanceId(pi.getId())
                .activityId(id)
                .timers()
                .list();
        if (timers.size() != 1) {
          problems.add(where + ": no timer at " + id + " (" + timers.size() + " found)");
          return;
        }
        try {
          engine.getManagementService().executeJob(timers.get(0).getId());
        } catch (RuntimeException e) {
          problems.add(where + ": the timer at " + id + " failed: " + e.getMessage());
          return;
        }
      } else if (step.has("expectEnded")) {
        String id = step.get("expectEnded").asText();
        boolean running =
            engine
                    .getRuntimeService()
                    .createProcessInstanceQuery()
                    .processInstanceId(pi.getId())
                    .count()
                > 0;
        long reached =
            engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(pi.getId())
                .activityId(id)
                .finished()
                .count();
        if (running || reached == 0) {
          problems.add(
              where + ": the case has not ended at " + id + (running ? " (still running)" : ""));
          return;
        }
      } else if (step.has("expectCalls")) {
        step.get("expectCalls")
            .fields()
            .forEachRemaining(
                e -> {
                  // A key ending in "*" counts the calls whose "METHOD path" starts with the rest
                  // (platform API 3.2), e.g. every write of one registry.
                  String key = e.getKey();
                  long count =
                      key.endsWith("*")
                          ? CALLS.stream()
                              .filter(c -> c.startsWith(key.substring(0, key.length() - 1)))
                              .count()
                          : CALLS.stream().filter(key::equals).count();
                  if (count != e.getValue().asLong()) {
                    problems.add(
                        where
                            + ": "
                            + count
                            + " calls to "
                            + e.getKey()
                            + ", expected "
                            + e.getValue()
                            + " (calls: "
                            + CALLS
                            + ")");
                  }
                });
      } else {
        problems.add(where + ": unknown step " + step);
        return;
      }
    }
    problems.addAll(outboxProblems(at, pi.getId()));
  }

  /**
   * The case's events wait in the outbox (delivery is off in tests): numbered 1, 2, 3 with no gap,
   * starting with {@code case-started}, and ending with {@code case-ended} once the case has ended.
   */
  private List<String> outboxProblems(String at, String processInstanceId) {
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "select seq, payload from or_case_event_outbox where process_instance_id = ?"
                + " order by seq",
            processInstanceId);
    List<String> found = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      long seq = ((Number) rows.get(i).get("seq")).longValue();
      if (seq != i + 1) {
        found.add(at + ": case event " + (i + 1) + " has sequence " + seq);
        return found;
      }
    }
    if (rows.isEmpty() || !type(rows.get(0)).equals("case-started")) {
      found.add(at + ": the case's first event is not case-started");
      return found;
    }
    boolean running =
        engine
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .count()
            > 0;
    String last = type(rows.get(rows.size() - 1));
    if (running == last.equals("case-ended")) {
      found.add(
          at
              + ": the case is "
              + (running ? "running" : "ended")
              + " but its last event is "
              + last);
    }
    return found;
  }

  private static final Pattern EVENT_TYPE = Pattern.compile("\"type\"\\s*:\\s*\"([^\"]+)\"");

  private static String type(Map<String, Object> row) {
    Matcher m = EVENT_TYPE.matcher(String.valueOf(row.get("payload")));
    return m.find() ? m.group(1) : "";
  }

  /**
   * The case's process-scope variables; from history once the case has ended (3.2), so a scenario
   * can check what a finished case computed.
   */
  private Map<String, Object> processVariables(String processInstanceId) {
    boolean running =
        engine
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .count()
            > 0;
    if (running) {
      return engine.getRuntimeService().getVariables(processInstanceId);
    }
    Map<String, Object> values = new java.util.HashMap<>();
    engine
        .getHistoryService()
        .createHistoricVariableInstanceQuery()
        .processInstanceId(processInstanceId)
        .list()
        .stream()
        .filter(v -> processInstanceId.equals(v.getActivityInstanceId()))
        .forEach(v -> values.put(v.getName(), v.getValue()));
    return values;
  }

  /**
   * Runs the case's due jobs until none is left; the problem when one fails, else null. A timer
   * that is not due yet is not run.
   */
  private String runJobs(ProcessInstance pi) {
    for (int i = 0; i < MAX_JOB_RUNS; i++) {
      List<Job> due =
          engine
              .getManagementService()
              .createJobQuery()
              .processInstanceId(pi.getId())
              .executable()
              .list();
      if (due.isEmpty()) {
        return null;
      }
      Job job = due.get(0);
      try {
        engine.getManagementService().executeJob(job.getId());
      } catch (RuntimeException e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
          cause = cause.getCause();
        }
        return "the job at "
            + activityOf(job)
            + " failed: "
            + e.getMessage()
            + " ("
            + cause.getMessage()
            + ")";
      }
    }
    return "more than " + MAX_JOB_RUNS + " jobs: a loop?";
  }

  private static final Pattern SERVICE_TASK =
      Pattern.compile(
          "<(?:\\w+:)?serviceTask\\b[^>]*?\\bid=\"([^\"]+)\"(.*?)</(?:\\w+:)?serviceTask>",
          Pattern.DOTALL);
  private static final Pattern FACTS_CALL = Pattern.compile("/rpc/(facts_[a-z0-9_]+)<");

  /** The process's tasks that load a case record's facts, by activity id, with their function. */
  private Map<String, String> factsTasks(ProcessInstance pi) {
    String xml =
        org.cibseven.bpm.model.bpmn.Bpmn.convertToString(
            engine.getRepositoryService().getBpmnModelInstance(pi.getProcessDefinitionId()));
    Map<String, String> out = new HashMap<>();
    Matcher task = SERVICE_TASK.matcher(xml);
    while (task.find()) {
      Matcher call = FACTS_CALL.matcher(task.group(2));
      if (call.find()) {
        out.put(task.group(1), call.group(1));
      }
    }
    return out;
  }

  /** Runs the case's due jobs at the given activities only. */
  private String runJobsAt(ProcessInstance pi, java.util.Set<String> activities) {
    if (activities.isEmpty()) {
      return null;
    }
    for (Job job :
        engine
            .getManagementService()
            .createJobQuery()
            .processInstanceId(pi.getId())
            .executable()
            .list()) {
      if (activities.contains(activityOf(job))) {
        try {
          engine.getManagementService().executeJob(job.getId());
        } catch (RuntimeException e) {
          return "the job at " + activityOf(job) + " failed: " + e.getMessage();
        }
      }
    }
    return null;
  }

  private String activityOf(Job job) {
    return engine
        .getManagementService()
        .createJobDefinitionQuery()
        .jobDefinitionId(job.getJobDefinitionId())
        .singleResult()
        .getActivityId();
  }

  /**
   * Authenticates as the scenario's user, creating it in the engine's identity tables; the user id,
   * or null when the step names none. The user is an admin of the engine, so its grants never get
   * in the way of the routing a scenario checks.
   */
  private String as(JsonNode user) {
    if (!user.isObject()) {
      return null;
    }
    IdentityService identity = engine.getIdentityService();
    String id = user.path("id").asText();
    User existing = identity.createUserQuery().userId(id).singleResult();
    User u = existing != null ? existing : identity.newUser(id);
    u.setFirstName(user.path("firstName").asText(""));
    u.setLastName(user.path("lastName").asText(""));
    u.setEmail(user.path("email").asText(""));
    identity.saveUser(u);
    identity.setAuthentication(id, List.of("camunda-admin"));
    return id;
  }

  private static HttpServer stub() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", FlowScenariosTest::answer);
      server.start();
      return server;
    } catch (IOException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private static void answer(HttpExchange exchange) throws IOException {
    String query = exchange.getRequestURI().getRawQuery();
    String call =
        exchange.getRequestMethod()
            + " "
            + exchange.getRequestURI().getPath()
            + (query == null ? "" : "?" + query);
    CALLS.add(call);
    byte[] request = exchange.getRequestBody().readAllBytes();
    int status;
    String body;
    JsonNode configured = configured(call);
    if (configured.isObject()) {
      status = configured.path("status").asInt(200);
      body = configured.path("body").toString();
    } else if (call.equals("POST /api/v1/integrations/pdf-render")) {
      String filename = JSON.readTree(request).path("filename").asText("document.pdf");
      status = 200;
      body = JSON.createObjectNode().put("filename", filename).put("base64", PDF_BASE64).toString();
    } else if (call.equals("POST /api/v1/integrations/mail-send")) {
      status = 200;
      body = "{\"messageId\": \"stub-message\"}";
    } else if (call.equals("POST /api/internal/documents/server-upload")) {
      status = 200;
      body = "{\"attachmentId\": \"stub-attachment-" + CALLS.size() + "\"}";
    } else if (call.startsWith("POST /rpc/upsert_")) {
      // A registry upsert (3.2) answers the stored row; the stub stores nothing and echoes the
      // body, so an output mapping that reads the key back sees it.
      status = 200;
      body = new String(request, StandardCharsets.UTF_8);
    } else if (call.equals("POST /rpc/issue_certificate")) {
      status = 200;
      body =
          JSON.createObjectNode()
              .put("token", "stub-certificate-token")
              .put("number", JSON.readTree(request).path("row").path("number").asText())
              .put("issuedOn", "2026-01-31")
              .toString();
    } else {
      status = 404;
      body = "{}";
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private static JsonNode configured(String call) {
    if (answers.has(call)) {
      return answers.path(call);
    }
    for (Map.Entry<String, JsonNode> e : answers.properties()) {
      String key = e.getKey();
      if (key.endsWith("*") && call.startsWith(key.substring(0, key.length() - 1))) {
        return e.getValue();
      }
    }
    return MissingNode.getInstance();
  }

  private Task openTask(ProcessInstance pi, String taskId) {
    List<Task> tasks =
        engine
            .getTaskService()
            .createTaskQuery()
            .processInstanceId(pi.getId())
            .taskDefinitionKey(taskId)
            .list();
    return tasks.size() == 1 ? tasks.get(0) : null;
  }

  /** A JSON literal against an engine value: numbers by value, everything else by text. */
  private static boolean same(JsonNode expected, Object actual) {
    if (expected.isNull()) {
      return actual == null;
    }
    if (actual == null) {
      return false;
    }
    if (expected.isNumber() && actual instanceof Number number) {
      return expected.decimalValue().compareTo(new java.math.BigDecimal(number.toString())) == 0;
    }
    return expected.isTextual()
        ? expected.textValue().equals(String.valueOf(actual))
        : expected.toString().equals(String.valueOf(actual).replace(" ", ""));
  }

  private static Map<String, Object> variables(JsonNode node) {
    Map<String, Object> out = new HashMap<>();
    for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> e = it.next();
      JsonNode v = e.getValue();
      Object value;
      if (v.isObject() || v.isArray()) {
        value = Spin.JSON(v.toString());
      } else if (v.isNull()) {
        value = null;
      } else if (v.isIntegralNumber()) {
        value = v.canConvertToInt() ? (Object) v.intValue() : (Object) v.longValue();
      } else if (v.isNumber()) {
        value = v.doubleValue();
      } else if (v.isBoolean()) {
        value = v.booleanValue();
      } else {
        value = v.asText();
      }
      out.put(e.getKey(), value);
    }
    return out;
  }

  /** A service's process key, from its variable policy. */
  private static String processKey(String service) throws IOException {
    Path policy = ENGINE.resolve("processes").resolve(service).resolve("variable-policy.json");
    return JSON.readTree(policy.toFile()).path("processDefinitionKey").asText();
  }

  private static List<Path> readmes() throws IOException {
    if (!Files.isDirectory(SPECS)) {
      return List.of();
    }
    try (Stream<Path> dirs = Files.list(SPECS)) {
      return dirs.map(d -> d.resolve("README.md")).filter(Files::exists).sorted().toList();
    }
  }
}
