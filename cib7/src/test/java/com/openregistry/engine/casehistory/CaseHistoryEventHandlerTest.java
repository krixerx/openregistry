package com.openregistry.engine.casehistory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The case events the engine writes to the outbox, on the engine's own transactions. */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CaseHistoryEventHandlerTest {

  private static final String KEY = "caseHistoryTest";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;
  @Autowired private DataSource dataSource;

  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void deploy() {
    jdbcTemplate = new JdbcTemplate(dataSource);
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey(KEY)
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("case-history-test")
          .addClasspathResource("casehistory/case-history-test.bpmn")
          .deploy();
    }
  }

  @AfterEach
  void signOut() {
    processEngine.getIdentityService().clearAuthentication();
  }

  private RuntimeService runtime() {
    return processEngine.getRuntimeService();
  }

  private TaskService tasks() {
    return processEngine.getTaskService();
  }

  private ProcessInstance startAs(String user, String key, Map<String, Object> variables) {
    IdentityService identityService = processEngine.getIdentityService();
    User existing = identityService.createUserQuery().userId(user).singleResult();
    User u = existing != null ? existing : identityService.newUser(user);
    u.setFirstName("Bart");
    u.setLastName("Simpson");
    u.setEmail(user + "@example.org");
    identityService.saveUser(u);
    identityService.setAuthentication(user, List.of("camunda-admin"));
    try {
      return runtime().startProcessInstanceByKey(key, variables);
    } finally {
      identityService.clearAuthentication();
    }
  }

  private Task openTask(String caseId) {
    return tasks().createTaskQuery().processInstanceId(caseId).singleResult();
  }

  private List<JsonNode> events(String caseId) {
    return jdbcTemplate
        .queryForList(
            "select payload from or_case_event_outbox where process_instance_id = ? order by seq",
            String.class,
            caseId)
        .stream()
        .map(JSON::readTree)
        .toList();
  }

  private static List<String> types(List<JsonNode> events) {
    return events.stream().map(e -> e.path("type").asString()).toList();
  }

  private static JsonNode only(List<JsonNode> events, String type) {
    List<JsonNode> matching =
        events.stream().filter(e -> type.equals(e.path("type").asString())).toList();
    assertThat(matching).hasSize(1);
    return matching.getFirst();
  }

  private static Map<String, JsonNode> data(List<JsonNode> events) {
    return events.stream()
        .filter(e -> "data-changed".equals(e.path("type").asString()))
        .collect(
            Collectors.toMap(e -> e.path("name").asString(), e -> e.path("value"), (a, b) -> b));
  }

  private int counterRows(String caseId) {
    return jdbcTemplate.queryForObject(
        "select count(*) from or_case_event_seq where process_instance_id = ?",
        Integer.class,
        caseId);
  }

  private static void assertGapless(List<JsonNode> events) {
    for (int i = 0; i < events.size(); i++) {
      assertThat(events.get(i).path("seq").asLong()).isEqualTo(i + 1L);
      assertThat(events.get(i).path("eventId").asString()).isNotBlank();
      assertThat(events.get(i).path("occurredAt").asString()).isNotBlank();
    }
  }

  @Test
  void vehicleRegistrationStartYieldsTheExpectedEventsInSequence() {
    String caseId = startAs("bart", "vehicleRegistration", Map.of()).getId();

    List<JsonNode> events = events(caseId);
    assertGapless(events);
    JsonNode started = events.getFirst();
    assertThat(started.path("type").asString()).isEqualTo("case-started");
    assertThat(started.path("serviceKey").asString()).isEqualTo("vehicleRegistration");
    assertThat(started.path("processDefinitionId").asString()).startsWith("vehicleRegistration:");
    assertThat(started.path("startedBy").asString()).isEqualTo("bart");
    assertThat(data(events)).containsKey("caseLanguage");
    assertThat(only(events, "case-named").path("name").asString()).isEqualTo("Bart Simpson");
    assertThat(runtime().getVariables(caseId)).doesNotContainKeys("firstName", "lastName");
    JsonNode opened = only(events, "step-opened");
    assertThat(opened.path("kind").asString()).isEqualTo("user");
    assertThat(opened.path("taskKey").asString()).isEqualTo("Task_SubmitDetails");
    assertThat(opened.path("formRef").asString()).isEqualTo("owner-vehicle");
    assertThat(opened.path("candidateGroup").isNull()).isTrue();
    assertThat(opened.path("assignee").asString()).isEqualTo("bart");
    assertThat(opened.path("stepId").asString()).isEqualTo(openTask(caseId).getId());
    assertThat(types(events)).doesNotContain("step-assigned");
  }

  @Test
  void aDeleteThatSkipsListenersCancelsTheOpenStepAndEndsTheCase() {
    String caseId = startAs("bart", "vehicleRegistration", Map.of()).getId();
    String taskId = openTask(caseId).getId();
    assertThat(counterRows(caseId)).isEqualTo(1);

    runtime().deleteProcessInstance(caseId, "draft deleted", true);

    List<JsonNode> events = events(caseId);
    assertGapless(events);
    assertThat(types(events).subList(events.size() - 2, events.size()))
        .containsExactly("step-cancelled", "case-ended");
    assertThat(only(events, "step-cancelled").path("stepId").asString()).isEqualTo(taskId);
    JsonNode ended = only(events, "case-ended");
    assertThat(ended.path("status").asString()).isEqualTo("cancelled");
    assertThat(ended.path("reason").asString()).isEqualTo("draft deleted");
    assertThat(ended.path("endActivityId").isNull()).isTrue();
    assertThat(counterRows(caseId)).isZero();
  }

  @Test
  void aFullRunReportsStepsAssignmentsOutcomeWaitSubProcessAndEnd() {
    String caseId = startAs("bart", KEY, Map.of("decision", "none")).getId();
    String submit = openTask(caseId).getId();
    tasks().complete(submit);
    String review = openTask(caseId).getId();
    tasks().claim(review, "homer");
    tasks().setAssignee(review, "marge");
    tasks().complete(review, Map.of("decision", "approve"));
    runtime().createMessageCorrelation("CaseHistoryTestGo").processInstanceId(caseId).correlate();
    Task sub =
        tasks().createTaskQuery().taskDefinitionKey("Task_SubStep").list().stream()
            .filter(t -> !t.getProcessInstanceId().equals(caseId))
            .filter(
                t ->
                    caseId.equals(
                        processEngine
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(t.getProcessInstanceId())
                            .singleResult()
                            .getRootProcessInstanceId()))
            .findFirst()
            .orElseThrow();
    tasks().complete(sub.getId());

    List<JsonNode> events = events(caseId);
    assertGapless(events);
    assertThat(
            types(events).stream()
                .filter(t -> !t.equals("data-changed"))
                .collect(Collectors.toList()))
        .containsExactly(
            "case-started",
            "case-named",
            "step-opened",
            "step-completed",
            "step-opened",
            "step-assigned",
            "step-assigned",
            "step-completed",
            "step-opened",
            "step-completed",
            "step-opened",
            "step-completed",
            "case-ended");
    List<JsonNode> assigned =
        events.stream().filter(e -> e.path("type").asString().equals("step-assigned")).toList();
    assertThat(assigned)
        .extracting(e -> e.path("assignee").asString())
        .containsExactly("homer", "marge");
    assertThat(assigned).allMatch(e -> e.path("stepId").asString().equals(review));
    JsonNode reviewDone =
        events.stream()
            .filter(e -> e.path("type").asString().equals("step-completed"))
            .filter(e -> e.path("stepId").asString().equals(review))
            .findFirst()
            .orElseThrow();
    assertThat(reviewDone.path("outcome").asString()).isEqualTo("approve");
    assertThat(reviewDone.path("assignee").asString()).isEqualTo("marge");
    JsonNode submitDone =
        events.stream()
            .filter(e -> e.path("type").asString().equals("step-completed"))
            .filter(e -> e.path("stepId").asString().equals(submit))
            .findFirst()
            .orElseThrow();
    assertThat(submitDone.path("outcome").isNull()).isTrue();
    JsonNode wait =
        events.stream()
            .filter(e -> e.path("kind").asString().equals("wait"))
            .findFirst()
            .orElseThrow();
    assertThat(wait.path("taskKey").asString()).isEqualTo("Task_Wait");
    assertThat(wait.path("name").asString()).isEqualTo("Wait for go");
    assertThat(wait.path("formRef").isNull()).isTrue();
    JsonNode reviewOpened =
        events.stream()
            .filter(e -> e.path("stepId").asString().equals(review))
            .findFirst()
            .orElseThrow();
    assertThat(reviewOpened.path("formRef").asString()).isEqualTo("review-form");
    assertThat(reviewOpened.path("candidateGroup").asString()).isEqualTo("civil-servant");
    assertThat(events).anyMatch(e -> e.path("stepId").asString().equals(sub.getId()));
    JsonNode ended = only(events, "case-ended");
    assertThat(ended.path("status").asString()).isEqualTo("completed");
    assertThat(ended.path("endActivityId").asString()).isEqualTo("EndEvent_Done");
    assertThat(data(events).get("decision").asString()).isEqualTo("approve");
    assertThat(events(sub.getProcessInstanceId())).isEmpty();
    assertThat(counterRows(caseId)).isZero();
  }

  @Test
  void anUnclaimReportsTheStepWithoutAssignee() {
    String caseId = startAs("bart", KEY, Map.of()).getId();
    tasks().complete(openTask(caseId).getId());
    String review = openTask(caseId).getId();
    tasks().claim(review, "homer");

    tasks().setAssignee(review, null);

    JsonNode last = events(caseId).getLast();
    assertThat(last.path("type").asString()).isEqualTo("step-assigned");
    assertThat(last.path("stepId").asString()).isEqualTo(review);
    assertThat(last.path("assignee").isNull()).isTrue();
  }

  @Test
  void aCompletionThatFailsLaterInItsTransactionLeavesNoEvent() {
    String caseId = startAs("bart", KEY, Map.of()).getId();
    tasks().complete(openTask(caseId).getId());
    String review = openTask(caseId).getId();
    int before = events(caseId).size();
    assertThat(types(events(caseId))).contains("case-started", "step-completed", "step-opened");

    assertThatThrownBy(() -> tasks().complete(review, Map.of("decision", "boom")))
        .hasMessageContaining("noSuchBean");

    assertThat(events(caseId)).hasSize(before);
    tasks().complete(review, Map.of("decision", "approve"));
    List<JsonNode> after = events(caseId);
    assertGapless(after);
    assertThat(data(after).get("decision").asString()).isEqualTo("approve");
  }

  @Test
  void anAssistedStartCarriesTheOwnerOperatorCodeAndSnapshot() {
    String snapshot =
        "{\"givenName\":\"Bart\",\"familyName\":\"Simpson\",\"contacts\":[{\"kind\":"
            + "\"email\",\"value\":\"bart@example.com\",\"primary\":true}]}";
    String caseId =
        startAs(
                "operator",
                "vehicleRegistration",
                Map.of(
                    "onBehalfOf", "person:42a69c2e-9756-4dda-92f1-801308eec169",
                    "assistedBy", "homer",
                    "applicantCode", "39001010001",
                    "personSnapshot", SpinValues.jsonValue(snapshot).create()))
            .getId();

    List<JsonNode> events = events(caseId);
    assertGapless(events);
    Map<String, JsonNode> data = data(events);
    assertThat(data.get("onBehalfOf").asString())
        .isEqualTo("person:42a69c2e-9756-4dda-92f1-801308eec169");
    assertThat(data.get("assistedBy").asString()).isEqualTo("homer");
    assertThat(data.get("applicantCode").asString()).isEqualTo("39001010001");
    assertThat(data.get("personSnapshot").path("contacts").get(0).path("value").asString())
        .isEqualTo("bart@example.com");
    assertThat(only(events, "step-opened").path("assignee").asString())
        .isEqualTo("person:42a69c2e-9756-4dda-92f1-801308eec169");
  }

  @Test
  void aStepCompletedByAnotherUserReportsTheAssigneeAndWhoCompletedIt() {
    String person = "person:42a69c2e-9756-4dda-92f1-801308eec169";
    String caseId =
        startAs(
                "operator",
                "vehicleRegistration",
                Map.of("onBehalfOf", person, "assistedBy", "homer"))
            .getId();
    IdentityService identityService = processEngine.getIdentityService();
    identityService.setAuthentication("homer", List.of("civil-servant"));
    try {
      tasks().complete(openTask(caseId).getId());
    } finally {
      identityService.clearAuthentication();
    }

    JsonNode completed = only(events(caseId), "step-completed");
    assertThat(completed.path("assignee").asString()).isEqualTo(person);
    assertThat(completed.path("completedBy").asString()).isEqualTo("homer");
  }

  @Test
  void aVariableOutsideTheAllowlistProducesNoRow() {
    String caseId = startAs("bart", KEY, Map.of()).getId();
    int before = events(caseId).size();

    runtime().setVariable(caseId, "consentRound", 42L);
    runtime().setVariable(caseId, "applicantToken", "secret-token-value");
    runtime().setVariable(caseId, "sendBackReason", "Missing page");

    List<JsonNode> events = events(caseId);
    assertThat(events).hasSize(before + 1);
    assertThat(events.getLast().path("name").asString()).isEqualTo("sendBackReason");
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from or_case_event_outbox where payload like ?",
                Integer.class,
                "%secret-token-value%"))
        .isZero();
  }

  @Test
  void aDeleteAtAWaitCancelsTheWaitStep() {
    String caseId = startAs("bart", KEY, Map.of()).getId();
    tasks().complete(openTask(caseId).getId());
    tasks().complete(openTask(caseId).getId(), Map.of("decision", "approve"));

    runtime().deleteProcessInstance(caseId, null);

    List<JsonNode> events = events(caseId);
    assertGapless(events);
    JsonNode cancelled = only(events, "step-cancelled");
    assertThat(cancelled.path("stepId").asString()).startsWith("Task_Wait:");
    JsonNode ended = only(events, "case-ended");
    assertThat(ended.path("status").asString()).isEqualTo("cancelled");
    assertThat(ended.path("reason").isNull()).isTrue();
    assertThat(counterRows(caseId)).isZero();
  }
}
