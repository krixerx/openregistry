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

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired CaseHistoryRepository cases;
  @Autowired CaseHistoryStepRepository steps;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean RegistryClient registry;
  @MockitoSpyBean CaseLock caseLock;

  private CaseFixtures fixtures;
  private String bart;
  private String draft;

  @BeforeEach
  void setUp() {
    fixtures = new CaseFixtures(ingest, json);
    bart = "bart-" + UUID.randomUUID();
    draft =
        fixtures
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

    mvc.perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("case_busy"));

    verify(engine, never()).deleteProcessInstance(anyString());
    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  private String submittedCase() {
    return fixtures
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0.plusSeconds(60))
        .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
        .complete("submit-1", bart, null)
        .openUser("review-1", "Task_Review", "review", "civil-servant", null)
        .apply();
  }

  @Test
  void draftsListsOnlyTheCallersUnsubmittedRunningCases() throws Exception {
    submittedCase();
    fixtures
        .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
        .end("cancelled", null)
        .apply();

    mvc.perform(get("/api/cases/drafts").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(1))
        .andExpect(jsonPath("$.processInstanceIds[0]").value(draft));
    mvc.perform(get("/api/cases/drafts").with(user("lisa-" + UUID.randomUUID())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(0));
  }

  @Test
  void starterDeletesTheirDraftAndALateCaseEndedLeavesNothingVisible() throws Exception {
    mvc.perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().isNoContent());

    verify(engine).deleteProcessInstance(draft);
    CaseHistory record = cases.findById(draft).orElseThrow();
    assertThat(record.isDeleted()).isTrue();
    assertThat(record.getData()).isNull();
    assertThat(steps.findByProcessInstanceIdOrderByPosition(draft)).isEmpty();

    ingest.apply(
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

    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isTrue();
    mvc.perform(get("/api/cases/{pi}/history", draft).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mvc.perform(get("/api/cases/drafts").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceIds.length()").value(0));
    mvc.perform(get("/api/cases").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(0));
  }

  @Test
  void anEngineFailureLeavesTheDraftAsItWas() throws Exception {
    doThrow(new HttpServerErrorException(HttpStatusCode.valueOf(503)))
        .when(engine)
        .deleteProcessInstance(draft);

    mvc.perform(delete("/api/cases/{pi}", draft).with(user(bart)))
        .andExpect(status().is5xxServerError());

    CaseHistory record = cases.findById(draft).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.RUNNING);
    assertThat(steps.findByProcessInstanceIdOrderByPosition(draft)).hasSize(1);
  }

  @Test
  void anotherApplicantGets404AndNothingIsDeleted() throws Exception {
    mvc.perform(delete("/api/cases/{pi}", draft).with(user("lisa")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No such case."));

    verify(engine, never()).deleteProcessInstance(anyString());
    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void reviewerCannotDeleteAnApplicantsDraft() throws Exception {
    mvc.perform(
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

    verify(engine, never()).deleteProcessInstance(anyString());
  }

  @Test
  void submittedCaseIsRefusedAsADraft() throws Exception {
    String submitted = submittedCase();

    mvc.perform(delete("/api/cases/{pi}", submitted).with(user(bart)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_a_draft"));

    verify(engine, never()).deleteProcessInstance(anyString());
    assertThat(cases.findById(submitted).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void endedCaseAndUnknownCaseGet404() throws Exception {
    String ended =
        fixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .end("cancelled", null)
            .apply();

    mvc.perform(delete("/api/cases/{pi}", ended).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mvc.perform(delete("/api/cases/{pi}", "pi-unknown").with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(engine, never()).deleteProcessInstance(anyString());
  }

  @Test
  void deleteWithoutJwtIs401() throws Exception {
    mvc.perform(delete("/api/cases/{pi}", draft))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));

    verify(engine, never()).deleteProcessInstance(anyString());
  }
}
