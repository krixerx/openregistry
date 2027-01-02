package com.openregistry.backend.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Who may read, draft, submit and start a form, what goes to the record and what to the engine, and
 * how a failed submission is repeated.
 */
@SpringBootTest(
    properties = {
      "app.forms.locations=classpath*:forms-test/*.yaml",
      "app.forms.policies=classpath*:forms-test/*-policy.json",
      "app.forms.schemas=classpath*:forms-test/schemas/*.json"
    })
@AutoConfigureMockMvc
class FormsControllerTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");
  private static final String ENTITY = "test-cases";
  private static final String DEFINITION = "testCases:3:def-1";

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbcTemplate;
  @MockitoBean CallerEngine callerEngine;
  @MockitoBean RegistryClient registryClient;
  @MockitoBean EngineClient engineClient;

  private final Map<String, ObjectNode> tasks = new ConcurrentHashMap<>();
  private final Map<String, ObjectNode> rows = new ConcurrentHashMap<>();
  private final AtomicBoolean engineDown = new AtomicBoolean();

  private CaseFixtures caseFixtures;
  private CaseFixtures.Case history;
  private String bart;
  private String lisa;
  private String caseId;
  private String taskId;

  @BeforeEach
  void setUp() {
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    String run = UUID.randomUUID().toString();
    bart = "bart-" + run;
    lisa = "lisa-" + run;
    caseId = "pi-" + run;
    taskId = "task-" + run;
    history =
        caseFixtures
            .start(caseId, "testCases", bart, T0)
            .engineTaskIds()
            .openUser(taskId, "Task_Form", "case-form", null, bart);
    history.apply();
    tasks.put(taskId, task(taskId, caseId, "case-form", bart));
    ObjectNode row = objectMapper.createObjectNode();
    row.put("caseId", caseId);
    row.put("status", "draft");
    row.put("ownerFirstName", "Bart");
    row.put("ownerEmail", "bart@example.org");
    rows.put(caseId, row);
    fakeEngine();
    fakeRegistry();
  }

  private ObjectNode task(String id, String pi, String form, String assignee) {
    ObjectNode task = objectMapper.createObjectNode();
    task.put("id", id);
    task.put("processInstanceId", pi);
    task.put("processDefinitionId", DEFINITION);
    task.putObject("camundaFormRef").put("key", form);
    if (assignee != null) {
      task.put("assignee", assignee);
    }
    return task;
  }

  private void fakeEngine() {
    when(callerEngine.task(anyString(), anyString()))
        .thenAnswer(i -> Optional.ofNullable(tasks.get(i.getArgument(1, String.class))));
    when(callerEngine.formVariables(anyString(), anyString()))
        .thenAnswer(i -> objectMapper.createObjectNode());
    doAnswer(
            i -> {
              if (engineDown.get()) {
                throw CallerEngine.EngineException.unavailable();
              }
              String id = i.getArgument(1, String.class);
              tasks.remove(id);
              if (id.equals(taskId)) {
                history.complete(id, bart, null).apply();
              }
              return null;
            })
        .when(callerEngine)
        .complete(anyString(), anyString(), any());
    when(callerEngine.start(anyString(), anyString(), any(), any()))
        .thenAnswer(
            i -> {
              ObjectNode started = objectMapper.createObjectNode();
              started.put("id", "pi-new");
              return started;
            });
  }

  private void fakeRegistry() {
    when(registryClient.get(eq(ENTITY), anyString()))
        .thenAnswer(
            i ->
                Optional.ofNullable(rows.get(i.getArgument(1, String.class)))
                    .map(r -> r.deepCopy()));
    when(registryClient.submit(eq(ENTITY), anyString(), anyString(), any(), any()))
        .thenAnswer(
            i -> {
              ObjectNode row = rows.get(i.getArgument(1, String.class));
              row.setAll(i.getArgument(4, ObjectNode.class));
              row.put("status", "submitted");
              row.put("operationId", i.getArgument(2, String.class));
              row.remove("draft");
              return row.deepCopy();
            });
    when(registryClient.saveDraft(eq(ENTITY), anyString(), any()))
        .thenAnswer(
            i -> {
              ObjectNode row = rows.get(i.getArgument(1, String.class));
              row.set("draft", i.getArgument(2, ObjectNode.class));
              return row.deepCopy();
            });
  }

  private static RequestPostProcessor user(String name, String... roles) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.claim("preferred_username", name)
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(roles))))
            .authorities(new RealmRoleAuthorities()));
  }

  private RequestPostProcessor homer() {
    return user("homer", "civil-servant");
  }

  private static String complete(String title) {
    return """
        {"variables": {
          "title": {"value": "%s", "type": "String"},
          "amount": {"value": 2500, "type": "Double"},
          "members": {"value": "[{\\"firstName\\": \\"Ann\\"}]", "type": "Json"},
          "age": {"value": 30, "type": "Integer"},
          "region": {"value": "abroad", "type": "String"},
          "ownerFirstName": {"value": "Bart", "type": "String"},
          "sendBackReason": {"value": "", "type": "String"}
        }}
        """
        .formatted(title);
  }

  // --- GET /api/forms/tasks/{taskId}

  @Test
  void ownerReadsTheRecordFieldsTheFormReads() throws Exception {
    rows.get(caseId).put("title", "Acme");
    mockMvc
        .perform(get("/api/forms/tasks/{t}", taskId).with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.values.title").value("Acme"))
        .andExpect(jsonPath("$.values.ownerFirstName").value("Bart"))
        .andExpect(jsonPath("$.draft").value(false));
  }

  @Test
  void aDraftIsWhatTheOwnerSeesInPlaceOfTheRow() throws Exception {
    rows.get(caseId).put("title", "Old").putObject("draft").put("title", "New");
    mockMvc
        .perform(get("/api/forms/tasks/{t}", taskId).with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.values.title").value("New"))
        .andExpect(jsonPath("$.draft").value(true));
  }

  @Test
  void anotherApplicantCannotReadTheTaskEvenWhenTheEngineShowsIt() throws Exception {
    mockMvc
        .perform(get("/api/forms/tasks/{t}", taskId).with(user(lisa)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(registryClient, never()).get(anyString(), anyString());
  }

  @Test
  void anUnknownTaskAndAMalformedIdAnswerNotFound() throws Exception {
    mockMvc
        .perform(get("/api/forms/tasks/{t}", "no-such-task").with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc
        .perform(get("/api/forms/tasks/{t}", "a b").with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void everyFormsPathRefusesACallerWithoutAToken() throws Exception {
    mockMvc.perform(get("/api/forms/tasks/{t}", taskId)).andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/forms/processes/{k}/start", "testCases")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/forms/cases/{c}", caseId)).andExpect(status().isUnauthorized());
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
  }

  // --- PUT /api/forms/tasks/{taskId}/draft

  @Test
  void theOwnerSavesADraftOfRecordFieldsOnly() throws Exception {
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"variables": {"title": {"value": "Half", "type": "String"},
                                   "members": {"value": "[]", "type": "Json"}}}
                    """))
        .andExpect(status().isNoContent());

    assertThat(rows.get(caseId).path("draft").path("title").asString()).isEqualTo("Half");
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
  }

  @Test
  void aCivilServantWhoMaySeeTheTaskCannotDraftIt() throws Exception {
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"title\": {\"value\": \"X\", \"type\": \"String\"}}}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    assertThat(rows.get(caseId).has("draft")).isFalse();
  }

  @Test
  void aDraftWithAFieldNotOnTheFormIsRefused() throws Exception {
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"variables\": {\"outcome\": {\"value\": \"ok\", \"type\": \"String\"}}}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("not_writable"));
    assertThat(rows.get(caseId).has("draft")).isFalse();
  }

  @Test
  void aDraftValueThatBreaksItsRuleIsRefused() throws Exception {
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"age\": {\"value\": 400, \"type\": \"Integer\"}}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_values"));
    assertThat(rows.get(caseId).has("draft")).isFalse();
  }

  // --- POST /api/forms/tasks/{taskId}

  @Test
  void submitWritesTheRecordFirstThenCompletesWithEngineFieldsOnly() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isNoContent());

    ObjectNode row = rows.get(caseId);
    assertThat(row.path("status").asString()).isEqualTo("submitted");
    assertThat(row.path("title").asString()).isEqualTo("Acme");
    assertThat(row.path("operationId").asString()).isEqualTo(taskId);
    org.mockito.ArgumentCaptor<ObjectNode> meta =
        org.mockito.ArgumentCaptor.forClass(ObjectNode.class);
    org.mockito.ArgumentCaptor<ObjectNode> sent =
        org.mockito.ArgumentCaptor.forClass(ObjectNode.class);
    verify(registryClient).submit(eq(ENTITY), eq(caseId), eq(taskId), meta.capture(), any());
    assertThat(meta.getValue().path("processDefinitionKey").asString()).isEqualTo("testCases");
    assertThat(meta.getValue().path("processDefinitionVersion").asInt()).isEqualTo(3);
    assertThat(meta.getValue().path("formId").asString()).isEqualTo("case-form");
    assertThat(meta.getValue().path("submittedBy").asString()).isEqualTo(bart);
    verify(callerEngine).complete(anyString(), eq(taskId), sent.capture());
    assertThat(sent.getValue().propertyNames()).containsExactly("sendBackReason");
    verify(callerEngine, never()).claim(anyString(), anyString(), anyString());
  }

  @Test
  void anIdentityFieldThatDiffersFromTheRecordIsRefused() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme").replace("\"Bart\"", "\"Mallory\"")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("identity_mismatch"));
    assertThat(rows.get(caseId).path("status").asString()).isEqualTo("draft");
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
  }

  @Test
  void anIncompleteFormIsRefusedBeforeAnythingIsWritten() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"variables\": {\"title\": {\"value\": \"Acme\", \"type\": \"String\"}}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_values"))
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("case-form")));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
  }

  @Test
  void aFieldTheFormDoesNotHaveIsRefused() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    complete("Acme")
                        .replace(
                            "\"variables\": {",
                            "\"variables\": {\"decision\": {\"value\": \"approve\", \"type\":"
                                + " \"String\"},")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("not_writable"));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void anotherApplicantCannotSubmitTheTaskAndTheRecordIsUnchanged() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(lisa))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Hijack")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    assertThat(rows.get(caseId).path("status").asString()).isEqualTo("draft");
    assertThat(rows.get(caseId).has("title")).isFalse();
  }

  @Test
  void aCivilServantCannotSubmitAnApplicantsForm() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Hijack")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void aCivilServantWhoIsACandidateOfTheOwnersAssignedTaskMayDraftAndSubmitIt() throws Exception {
    when(callerEngine.isCandidate(anyString(), eq(taskId), eq("homer"))).thenReturn(true);

    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"variables\": {\"title\": {\"value\": \"Half\", \"type\": \"String\"}}}"))
        .andExpect(status().is2xxSuccessful());
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Assisted")))
        .andExpect(status().isNoContent());

    org.mockito.ArgumentCaptor<ObjectNode> meta =
        org.mockito.ArgumentCaptor.forClass(ObjectNode.class);
    verify(registryClient).submit(eq(ENTITY), eq(caseId), eq(taskId), meta.capture(), any());
    assertThat(meta.getValue().path("submittedBy").asString()).isEqualTo("homer");
    assertThat(rows.get(caseId).path("title").asString()).isEqualTo("Assisted");
  }

  @Test
  void anUnassignedGroupTaskIsClaimedForTheCallerBeforeItCompletes() throws Exception {
    tasks.put(taskId, task(taskId, caseId, "case-form", null));
    when(callerEngine.isCandidate(anyString(), eq(taskId), eq("homer"))).thenReturn(true);

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Claimed")))
        .andExpect(status().isNoContent());

    org.mockito.InOrder order = org.mockito.Mockito.inOrder(callerEngine);
    order.verify(callerEngine).claim(anyString(), eq(taskId), eq("homer"));
    order.verify(callerEngine).complete(anyString(), eq(taskId), any());
  }

  @Test
  void aCivilServantCannotReviewACaseTheyAppliedFor() throws Exception {
    String servant = "servant-" + UUID.randomUUID();
    String ownCase = "pi-" + UUID.randomUUID();
    String review = "review-" + UUID.randomUUID();
    caseFixtures
        .start(ownCase, "testCases", servant, T0)
        .engineTaskIds()
        .openUser(review, "Task_Review", "case-form", "civil-servant", null)
        .apply();
    tasks.put(review, task(review, ownCase, "case-form", null));
    when(callerEngine.isCandidate(anyString(), eq(review), eq(servant))).thenReturn(true);

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", review)
                .with(user(servant, "civil-servant", "applicant"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Mine")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("own_case"));
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", review)
                .with(user(servant, "civil-servant", "applicant"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Mine")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("own_case"));

    verify(callerEngine, never()).claim(anyString(), eq(review), anyString());
    verify(callerEngine, never()).complete(anyString(), eq(review), any());
    verify(callerEngine, never()).saveLocal(anyString(), eq(review), any());
    verify(registryClient, never()).submit(anyString(), eq(ownCase), anyString(), any(), any());
  }

  @Test
  void aCivilServantCannotReviewTheirAssistedCaseBeforeItMovesToTheirAccount() throws Exception {
    String servant = "servant-" + UUID.randomUUID();
    String code = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    String assisted = "pi-" + UUID.randomUUID();
    String review = "review-" + UUID.randomUUID();
    jdbcTemplate.update(
        "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
        code,
        servant,
        Timestamp.from(T0));
    when(engineClient.getStringVariable(assisted, "initiator"))
        .thenThrow(new IllegalStateException("down"));
    caseFixtures
        .start(assisted, "testCases", "service-account", T0)
        .data("onBehalfOf", "\"person:p-1\"")
        .data("assistedBy", "\"homer\"")
        .data("applicantCode", "\"" + code + "\"")
        .engineTaskIds()
        .openUser(review, "Task_Review", "case-form", "civil-servant", null)
        .apply();
    tasks.put(review, task(review, assisted, "case-form", null));
    when(callerEngine.isCandidate(anyString(), eq(review), anyString())).thenReturn(true);

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", review)
                .with(user(servant, "civil-servant", "applicant"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Mine")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("own_case"));
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", review)
                .with(user(servant, "civil-servant", "applicant"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Mine")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("own_case"));

    verify(callerEngine, never()).claim(anyString(), eq(review), anyString());
    verify(callerEngine, never()).complete(anyString(), eq(review), any());
    verify(registryClient, never()).submit(anyString(), eq(assisted), anyString(), any(), any());
  }

  @Test
  void anApplicantSubmitsTheirOwnTaskEvenWhenTheDeskMayAlsoFillItIn() throws Exception {
    String own = "owner-" + UUID.randomUUID();
    history.openUser(own, "Task_Owner", "case-form", "civil-servant", bart).apply();
    tasks.put(own, task(own, caseId, "case-form", bart));

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", own)
                .with(user(bart, "applicant"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Mine")))
        .andExpect(status().isNoContent());

    verify(callerEngine).complete(anyString(), eq(own), any());
  }

  @Test
  void aFailedClaimDoesNotStopTheSubmission() throws Exception {
    tasks.put(taskId, task(taskId, caseId, "case-form", null));
    when(callerEngine.isCandidate(anyString(), eq(taskId), eq("homer"))).thenReturn(true);
    doThrow(CallerEngine.EngineException.unavailable())
        .when(callerEngine)
        .claim(anyString(), anyString(), anyString());

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Unclaimed")))
        .andExpect(status().isNoContent());

    verify(callerEngine).complete(anyString(), eq(taskId), any());
  }

  @Test
  void aCivilServantWhoIsNotACandidateOfTheAssignedTaskCannotSubmitIt() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Hijack")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(callerEngine).isCandidate(anyString(), eq(taskId), eq("homer"));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void theEnginesPolicyRefusalIsNotWritableAndAnyOther403IsForbidden() throws Exception {
    doThrow(new CallerEngine.EngineException(403, "VariablePolicyViolation", "not writable"))
        .doThrow(new CallerEngine.EngineException(403, "AuthorizationException", "no grant"))
        .when(callerEngine)
        .complete(anyString(), eq(taskId), any());

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("not_writable"));
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
  }

  @Test
  void aSubmitThatArrivesAfterTheEngineReadTheRecordIsRefusedAndCompletesNothing()
      throws Exception {
    when(registryClient.submit(eq(ENTITY), eq(caseId), eq(taskId), any(), any()))
        .thenThrow(new RegistryException(RegistryException.Kind.CONSUMED, "consumed"));

    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Late")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("submission_closed"));
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
    assertThat(rows.get(caseId).has("title")).isFalse();
  }

  @Test
  void anUnknownTaskIsPendingOnSubmitAndNotFoundOnDraft() throws Exception {
    // The case history can lag behind the engine.
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", "no-such-task")
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("submission_pending"));
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", "no-such-task")
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"title\": {\"value\": \"X\", \"type\": \"String\"}}}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void anUnreachableEngineAnswers502OnEveryTaskPathAndWritesNoRecord() throws Exception {
    when(callerEngine.task(anyString(), anyString()))
        .thenThrow(CallerEngine.EngineException.unavailable());

    mockMvc
        .perform(get("/api/forms/tasks/{t}", taskId).with(user(bart)))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("engine_failed"));
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"variables\": {\"title\": {\"value\": \"X\", \"type\": \"String\"}}}"))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("engine_failed"));
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("engine_failed"));
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
    verify(registryClient, never()).saveDraft(anyString(), anyString(), any());
  }

  @Test
  void aRetriedSubmitAnswersAlreadySubmittedAndWritesNothingTwice() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("already_submitted"));

    verify(registryClient, times(1)).submit(anyString(), anyString(), anyString(), any(), any());
    verify(callerEngine, times(1)).complete(anyString(), anyString(), any());
  }

  @Test
  void aRetryOfSomeoneElsesCompletedTaskAnswersNotFound() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(lisa))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void aRecordWrittenBeforeTheEngineFailedIsCompletedByTheRetry() throws Exception {
    engineDown.set(true);
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("engine_failed"));
    assertThat(rows.get(caseId).path("status").asString()).isEqualTo("submitted");
    assertThat(tasks).containsKey(taskId);

    engineDown.set(false);
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isNoContent());
    assertThat(tasks).doesNotContainKey(taskId);
    assertThat(rows.get(caseId).path("operationId").asString()).isEqualTo(taskId);
    verify(registryClient, times(2)).submit(eq(ENTITY), eq(caseId), eq(taskId), any(), any());
  }

  @Test
  void anUnreachableRegistryLeavesTheTaskOpen() throws Exception {
    when(registryClient.submit(eq(ENTITY), anyString(), anyString(), any(), any()))
        .thenThrow(new RegistryException(RegistryException.Kind.UNAVAILABLE, "down"));
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(complete("Acme")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("registry_unavailable"));
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
    assertThat(tasks).containsKey(taskId);
  }

  @Test
  void aReviewFormWithoutRecordFieldsGoesToTheEngineOnly() throws Exception {
    String review = "review-" + UUID.randomUUID();
    tasks.put(review, task(review, caseId, "case-review", "homer"));
    mockMvc
        .perform(
            post("/api/forms/tasks/{t}", review)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"variables\": {\"decision\": {\"value\": \"approve\", \"type\": \"String\"}}}"))
        .andExpect(status().isNoContent());
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
    verify(callerEngine).complete(anyString(), eq(review), any());
  }

  // --- POST /api/forms/processes/{processKey}/start

  @Test
  void aStartWithoutFieldsStartsTheCase() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/processes/{k}/start", "testCases")
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("pi-new"));
  }

  @Test
  void aStartCarryingAnApplicationFieldIsRefused() throws Exception {
    mockMvc
        .perform(
            post("/api/forms/processes/{k}/start", "testCases")
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"variables\": {\"title\": {\"value\": \"Acme\", \"type\": \"String\"}}}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("not_writable"));
    verify(callerEngine, never()).start(anyString(), anyString(), any(), any());
  }

  // --- staged uploads, docs/security.md rule 6

  private static String upload(String owner, String filename) {
    return "{\"pendingKey\": \"pending/%s/u-1/id.png\", \"filename\": \"%s\", \"contentType\": \"image/png\"}"
        .formatted(owner, filename);
  }

  /** The body of a form whose one variable holds the JSON as text, as the portal sends it. */
  private String variable(String name, String type, String value) {
    ObjectNode body = objectMapper.createObjectNode();
    body.putObject("variables").putObject(name).put("type", type).put("value", value);
    return body.toString();
  }

  private void refusedAsInvalid(MockHttpServletRequestBuilder request, String body)
      throws Exception {
    mockMvc
        .perform(request.contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_values"));
    verify(callerEngine, never()).complete(anyString(), anyString(), any());
    verify(callerEngine, never()).saveLocal(anyString(), anyString(), any());
    verify(callerEngine, never()).start(anyString(), anyString(), any(), any());
    verify(registryClient, never()).submit(anyString(), anyString(), anyString(), any(), any());
    verify(registryClient, never()).saveDraft(anyString(), anyString(), any());
  }

  @Test
  void aStagedUploadOfSomebodyElseIsRefusedOnSubmitDraftAndStart() throws Exception {
    String foreign = variable("pendingDoc", "Json", upload(lisa, "id.png"));

    refusedAsInvalid(post("/api/forms/tasks/{t}", taskId).with(user(bart)), foreign);
    refusedAsInvalid(put("/api/forms/tasks/{t}/draft", taskId).with(user(bart)), foreign);
    refusedAsInvalid(post("/api/forms/processes/{k}/start", "testCases").with(user(bart)), foreign);
  }

  @Test
  void aForeignUploadIsFoundInAListInAListAndInText() throws Exception {
    String nested = "[{\"files\": [" + upload(lisa, "id.png") + "]}]";
    for (String type : List.of("Json", "String")) {
      refusedAsInvalid(
          put("/api/forms/tasks/{t}/draft", taskId).with(user(bart)),
          variable("members", type, nested));
    }
  }

  @Test
  void aForeignUploadIsRefusedOnAFormWithoutADescriptor() throws Exception {
    String other = "other-" + UUID.randomUUID();
    ObjectNode task = task(other, caseId, "plain-form", bart);
    task.put("processDefinitionId", "undescribed:1:def-9");
    tasks.put(other, task);

    refusedAsInvalid(
        post("/api/forms/tasks/{t}", other).with(user(bart)),
        variable("file", "Json", upload(lisa, "id.png")));
    refusedAsInvalid(
        put("/api/forms/tasks/{t}/draft", other).with(user(bart)),
        variable("file", "Json", upload(lisa, "id.png")));
  }

  @Test
  void aKeyThatLeavesTheCallersPrefixAndAnUnusableFileNameAreRefused() throws Exception {
    for (String value :
        List.of(
            "{\"pendingKey\": \"pending/" + bart + "/../" + lisa + "/id.png\"}",
            "{\"pendingKey\": \"process/pi-1/u-1/id.png\"}",
            "{\"pendingKey\": 7}",
            upload(bart, "a".repeat(256)),
            upload(bart, "id\\n.png"),
            upload(lisa, "id.png") + " trailing")) {
      refusedAsInvalid(
          put("/api/forms/tasks/{t}/draft", taskId).with(user(bart)),
          variable("pendingDoc", "Json", value));
      refusedAsInvalid(
          put("/api/forms/tasks/{t}/draft", taskId).with(user(bart)),
          variable("title", "String", value));
    }
  }

  @Test
  void theCallersOwnUploadAndTextThatOnlyLooksLikeJsonPass() throws Exception {
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(variable("pendingDoc", "Json", upload(bart, "id.png"))))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(user(bart))
                .contentType(MediaType.APPLICATION_JSON)
                .content(variable("title", "String", "[draft] my car")))
        .andExpect(status().isNoContent());
  }

  @Test
  void aCivilServantFilesTheirOwnUploadOnACaseTheyAssist() throws Exception {
    when(callerEngine.isCandidate(anyString(), eq(taskId), eq("homer"))).thenReturn(true);

    mockMvc
        .perform(
            put("/api/forms/tasks/{t}/draft", taskId)
                .with(homer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(variable("pendingDoc", "Json", upload("homer", "id.png"))))
        .andExpect(status().isNoContent());
    verify(callerEngine).saveLocal(anyString(), eq(taskId), any());
  }

  // --- GET /api/forms/cases/{caseId}

  @Test
  void theOwnerAndACivilServantReadTheSubmittedFieldsOfACase() throws Exception {
    rows.get(caseId).put("title", "Acme").put("status", "submitted");
    mockMvc
        .perform(get("/api/forms/cases/{c}", caseId).param("form", "case-form").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.values.title").value("Acme"));
    mockMvc
        .perform(get("/api/forms/cases/{c}", caseId).param("form", "case-form").with(homer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.values.title").value("Acme"));
  }

  @Test
  void anotherApplicantCannotReadACase() throws Exception {
    mockMvc
        .perform(get("/api/forms/cases/{c}", caseId).param("form", "case-form").with(user(lisa)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(registryClient, never()).get(anyString(), anyString());
  }
}
