package com.openregistry.backend.incidents;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.Backoffice;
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
import tools.jackson.databind.node.ObjectNode;

/** Incidents and their retry through the real filter chain, with the engine faked. */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentsControllerTest {

  @Autowired MockMvc mockMvc;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean CallerEngine callerEngine;
  @MockitoBean EngineClient engineClient;

  private static RequestPostProcessor token(String name, String azp, String... roles) {
    return jwt()
        .jwt(
            j ->
                j.claim("preferred_username", name)
                    .claim("azp", azp)
                    .claim("realm_access", Map.of("roles", List.of(roles))))
        .authorities(new RealmRoleAuthorities());
  }

  private static RequestPostProcessor homerInTheBackoffice() {
    return Backoffice.through(token("homer", Backoffice.CLIENT, "civil-servant", "applicant"));
  }

  private ObjectNode incident(String id, String type, String configuration) {
    ObjectNode incident = objectMapper.createObjectNode();
    incident.put("id", id);
    incident.put("processDefinitionId", "testCases:3:def-1");
    incident.put("processInstanceId", "pi-1");
    incident.put("incidentTimestamp", "2026-12-21T08:00:00.000+0000");
    incident.put("incidentType", type);
    incident.put("activityId", "Task_Send");
    incident.put("incidentMessage", "502 from mail-send");
    incident.put("configuration", configuration);
    return incident;
  }

  @Test
  void aCivilServantListsTheIncidentsWithoutTheirJobIds() throws Exception {
    when(callerEngine.incidents(anyString()))
        .thenReturn(
            objectMapper
                .createArrayNode()
                .add(incident("inc-1", "failedJob", "job-1"))
                .add(incident("inc-2", "failedExternalTask", "ext-1")));

    mockMvc
        .perform(get("/api/backoffice/incidents").with(homerInTheBackoffice()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value("inc-1"))
        .andExpect(jsonPath("$[0].retryable").value(true))
        .andExpect(jsonPath("$[1].retryable").value(false))
        .andExpect(jsonPath("$[0].configuration").doesNotExist());
  }

  @Test
  void theRetryRestartsTheIncidentsOwnJob() throws Exception {
    when(callerEngine.incident(anyString(), eq("inc-1")))
        .thenReturn(Optional.of(incident("inc-1", "failedJob", "job-1")));

    mockMvc
        .perform(post("/api/backoffice/incidents/{id}/retry", "inc-1").with(homerInTheBackoffice()))
        .andExpect(status().isNoContent());

    verify(callerEngine).setJobRetries(anyString(), eq("job-1"), eq(1));
  }

  @Test
  void anIncidentThatIsNoFailedJobCannotBeRetried() throws Exception {
    when(callerEngine.incident(anyString(), eq("inc-2")))
        .thenReturn(Optional.of(incident("inc-2", "failedExternalTask", "ext-1")));

    mockMvc
        .perform(post("/api/backoffice/incidents/{id}/retry", "inc-2").with(homerInTheBackoffice()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_retryable"));

    verify(callerEngine, never()).setJobRetries(anyString(), anyString(), anyInt());
  }

  @Test
  void anIncidentTheCallerMayNotSeeIsNotFoundAndNothingIsRetried() throws Exception {
    when(callerEngine.incident(anyString(), eq("inc-x"))).thenReturn(Optional.empty());

    mockMvc
        .perform(post("/api/backoffice/incidents/{id}/retry", "inc-x").with(homerInTheBackoffice()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(callerEngine, never()).setJobRetries(anyString(), anyString(), anyInt());
  }

  @Test
  void anEngineThatRefusesTheRetryAnswersNotFound() throws Exception {
    when(callerEngine.incident(anyString(), eq("inc-1")))
        .thenReturn(Optional.of(incident("inc-1", "failedJob", "job-1")));
    org.mockito.Mockito.doThrow(new EngineException(403, "AuthorizationException", "no grant"))
        .when(callerEngine)
        .setJobRetries(anyString(), eq("job-1"), anyInt());

    mockMvc
        .perform(post("/api/backoffice/incidents/{id}/retry", "inc-1").with(homerInTheBackoffice()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void anApplicantIsRefused() throws Exception {
    mockMvc
        .perform(
            get("/api/backoffice/incidents")
                .with(token("bart", "openregistry-frontend", "applicant")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
  }

  @Test
  void aCivilServantOutsideTheBackofficeIsRefused() throws Exception {
    mockMvc
        .perform(
            post("/api/backoffice/incidents/{id}/retry", "inc-1")
                .with(token("homer", Backoffice.CLIENT, "civil-servant", "applicant")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));

    verify(callerEngine, never()).setJobRetries(anyString(), anyString(), anyInt());
  }

  @Test
  void noTokenIsUnauthorized() throws Exception {
    mockMvc.perform(get("/api/backoffice/incidents")).andExpect(status().isUnauthorized());
  }
}
