package com.openregistry.backend.tasks;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The task endpoints with the engine faked behind the caller's Bearer. */
@SpringBootTest
@AutoConfigureMockMvc
class TasksControllerTest {

  @Autowired MockMvc mockMvc;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean CallerEngine callerEngine;
  @MockitoBean EngineClient engineClient;

  private static RequestPostProcessor bart() {
    return jwt()
        .jwt(
            j ->
                j.claim("preferred_username", "bart")
                    .claim("realm_access", Map.of("roles", List.of("applicant"))))
        .authorities(new RealmRoleAuthorities());
  }

  private ObjectNode task(String id) {
    ObjectNode task = objectMapper.createObjectNode();
    task.put("id", id);
    task.put("name", "Fill in the application");
    task.put("created", "2026-12-21T08:00:00.000+0000");
    task.put("processInstanceId", "pi-1");
    task.put("processDefinitionId", "testCases:3:def-1");
    task.put("taskDefinitionKey", "Task_Form");
    task.put("assignee", "bart");
    task.put("executionId", "exec-1");
    ObjectNode ref = task.putObject("camundaFormRef");
    ref.put("key", "case-form");
    ref.put("binding", "deployment");
    ref.putNull("version");
    return task;
  }

  @Test
  void theCallersTasksAreListedInTheGatewaysOwnShape() throws Exception {
    ArrayNode list = objectMapper.createArrayNode().add(task("t-1"));
    when(callerEngine.tasks(anyString(), isNull())).thenReturn(list);

    mockMvc
        .perform(get("/api/tasks").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value("t-1"))
        .andExpect(jsonPath("$[0].taskDefinitionKey").value("Task_Form"))
        .andExpect(jsonPath("$[0].camundaFormRef.key").value("case-form"))
        .andExpect(jsonPath("$[0].assignee").value("bart"))
        .andExpect(jsonPath("$[0].executionId").doesNotExist());
  }

  @Test
  void theTasksOfOneCaseAreAskedOfTheEngineForThatCase() throws Exception {
    when(callerEngine.tasks(anyString(), eq("pi-1")))
        .thenReturn(objectMapper.createArrayNode().add(task("t-1")));

    mockMvc
        .perform(get("/api/tasks").param("processInstanceId", "pi-1").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1));
  }

  @Test
  void workableTasksAreAskedForTheCallerAndNobodyElse() throws Exception {
    when(callerEngine.workableTasks(anyString(), eq("bart"))).thenReturn(List.of(task("t-1")));

    mockMvc
        .perform(
            get("/api/tasks").param("workable", "true").param("assignee", "homer").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value("t-1"));

    verify(callerEngine, never()).tasks(anyString(), isNull());
  }

  @Test
  void workableTasksOfOneCaseLeaveOutTheOtherCases() throws Exception {
    ObjectNode other = task("t-2");
    other.put("processInstanceId", "pi-2");
    when(callerEngine.workableTasks(anyString(), eq("bart")))
        .thenReturn(List.of(task("t-1"), other));

    mockMvc
        .perform(
            get("/api/tasks")
                .param("workable", "true")
                .param("processInstanceId", "pi-2")
                .with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value("t-2"));
  }

  @Test
  void aMalformedCaseIdListsNothingAndAsksTheEngineNothing() throws Exception {
    mockMvc
        .perform(get("/api/tasks").param("processInstanceId", "../x").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(0));

    verify(callerEngine, never()).tasks(anyString(), anyString());
  }

  @Test
  void aTaskTheEngineDoesNotShowTheCallerIsNotFound() throws Exception {
    when(callerEngine.task(anyString(), eq("t-other"))).thenReturn(Optional.empty());

    mockMvc
        .perform(get("/api/tasks/{id}", "t-other").with(bart()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void aVisibleTaskIsReturned() throws Exception {
    when(callerEngine.task(anyString(), eq("t-1"))).thenReturn(Optional.of(task("t-1")));

    mockMvc
        .perform(get("/api/tasks/{id}", "t-1").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceId").value("pi-1"));
  }

  @Test
  void theFormOfAnotherPersonsTaskIsNotFound() throws Exception {
    when(callerEngine.deployedForm(anyString(), eq("t-other")))
        .thenThrow(new EngineException(403, "AuthorizationException", "no grant"));

    mockMvc
        .perform(get("/api/tasks/{id}/form", "t-other").with(bart()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void theFormOfAVisibleTaskIsTheDeployedForm() throws Exception {
    ObjectNode form = objectMapper.createObjectNode();
    form.put("id", "case-form");
    when(callerEngine.deployedForm(anyString(), eq("t-1"))).thenReturn(form);

    mockMvc
        .perform(get("/api/tasks/{id}/form", "t-1").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("case-form"));
  }

  @Test
  void anEngineOutageIsABadGateway() throws Exception {
    when(callerEngine.tasks(anyString(), isNull()))
        .thenThrow(new EngineException(502, null, "The engine could not be reached."));

    mockMvc
        .perform(get("/api/tasks").with(bart()))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("engine_failed"));
  }

  @Test
  void noTokenIsUnauthorized() throws Exception {
    mockMvc.perform(get("/api/tasks")).andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/tasks/{id}/form", "t-1")).andExpect(status().isUnauthorized());
  }
}
