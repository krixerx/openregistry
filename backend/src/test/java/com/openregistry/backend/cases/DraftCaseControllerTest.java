package com.openregistry.backend.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseBusyException;
import com.openregistry.backend.casehistory.CaseEventBatch;
import com.openregistry.backend.casehistory.CaseEventBatch.CaseEvent;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.casehistory.CaseHistoryStepRepository;
import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.RegistryClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.HttpServerErrorException;
import tools.jackson.databind.ObjectMapper;

/**
 * Only the applicant may delete a draft, only before the first completed step, and nobody else
 * learns that it exists.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DraftCaseControllerTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired CaseHistoryStepRepository caseHistoryStepRepository;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean EngineClient engineClient;
  @MockitoBean RegistryClient registryClient;
  @MockitoSpyBean CaseLock caseLock;

  private CaseFixtures caseFixtures;
  private String bart;
  private String draft;

  @BeforeEach
  void setUp() {
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    bart = "bart-" + UUID.randomUUID();
    draft =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .data("plateNumber", "\"ABC123\"")
            .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
            .apply();
  }

  private static JwtRequestPostProcessor user(String name) {
    return jwt().jwt(j -> j.claim("preferred_username", name));
  }

  @Test
  void aDraftIsKeptWhileTooManyCasesAreLocked() throws Exception {
    doThrow(new CaseBusyException()).when(caseLock).hold(eq(draft), any());

    mockMvc
        .perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("case_busy"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  private String submittedCase() {
    return caseFixtures
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0.plusSeconds(60))
        .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
        .complete("submit-1", bart, null)
        .openUser("review-1", "Task_Review", "review", "civil-servant", null)
        .apply();
  }

  @Test
  void draftsListsOnlyTheCallersUnsubmittedRunningCases() throws Exception {
    submittedCase();
    caseFixtures
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
        .end("cancelled", null)
        .apply();

    mockMvc
        .perform(get("/api/cases/drafts").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(1))
        .andExpect(jsonPath("$.processInstanceIds[0]").value(draft));
    mockMvc
        .perform(get("/api/cases/drafts").with(user("lisa-" + UUID.randomUUID())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(0));
  }

  @Test
  void starterDeletesTheirDraftAndALateCaseEndedLeavesNothingVisible() throws Exception {
    mockMvc
        .perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().isNoContent());

    verify(engineClient).deleteProcessInstance(draft);
    CaseHistory record = caseHistoryRepository.findById(draft).orElseThrow();
    assertThat(record.isDeleted()).isTrue();
    assertThat(record.getData()).isNull();
    assertThat(caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(draft)).isEmpty();

    caseHistoryIngest.apply(
        new CaseEventBatch(
            draft,
            List.of(
                new CaseEvent(
                    UUID.randomUUID().toString(),
                    4L,
                    T0.plusSeconds(5),
                    "case-ended",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "cancelled",
                    null,
                    "deleted"))));

    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isTrue();
    mockMvc
        .perform(get("/api/cases/{pi}/history", draft).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc
        .perform(get("/api/cases/drafts").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(0));
    mockMvc
        .perform(get("/api/cases").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(0));
  }

  @Test
  void anEngineFailureLeavesTheDraftAsItWas() throws Exception {
    doThrow(new HttpServerErrorException(HttpStatusCode.valueOf(503)))
        .when(engineClient)
        .deleteProcessInstance(draft);

    mockMvc
        .perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().is5xxServerError());

    CaseHistory record = caseHistoryRepository.findById(draft).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.RUNNING);
    assertThat(caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(draft)).hasSize(1);
  }

  @Test
  void anotherApplicantGets404AndNothingIsDeleted() throws Exception {
    mockMvc
        .perform(delete("/api/cases/{pi}", draft).with(user("lisa")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No such case."));

    verify(engineClient, never()).deleteProcessInstance(anyString());
    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void reviewerCannotDeleteAnApplicantsDraft() throws Exception {
    mockMvc
        .perform(
            delete("/api/cases/{pi}", draft)
                .with(
                    jwt()
                        .jwt(
                            j ->
                                j.claim("preferred_username", "homer")
                                    .claim(
                                        "realm_access",
                                        Map.of(
                                            "roles",
                                            List.of("civil-servant", "openregistry-admin"))))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
  }

  @Test
  void submittedCaseIsRefusedAsADraft() throws Exception {
    String submitted = submittedCase();

    mockMvc
        .perform(delete("/api/cases/{pi}", submitted).with(user(bart)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_a_draft"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
    assertThat(caseHistoryRepository.findById(submitted).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void endedCaseAndUnknownCaseGet404() throws Exception {
    String ended =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .end("cancelled", null)
            .apply();

    mockMvc
        .perform(delete("/api/cases/{pi}", ended).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc
        .perform(delete("/api/cases/{pi}", "pi-unknown").with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
  }

  @Test
  void deleteWithoutJwtIs401() throws Exception {
    mockMvc
        .perform(delete("/api/cases/{pi}", draft))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
  }
}
