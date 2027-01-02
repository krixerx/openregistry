package com.openregistry.backend.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** The draft row of the case record goes first, and if it cannot be deleted the case stays. */
@SpringBootTest(
    properties = {
      "app.forms.locations=classpath*:forms-test/*.yaml",
      "app.forms.policies=classpath*:forms-test/*-policy.json",
      "app.forms.schemas=classpath*:forms-test/schemas/*.json"
    })
@AutoConfigureMockMvc
class DraftCaseRecordTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean EngineClient engineClient;
  @MockitoBean RegistryClient registryClient;

  private String bart;
  private String draft;

  @BeforeEach
  void setUp() {
    bart = "bart-" + UUID.randomUUID();
    draft =
        new CaseFixtures(caseHistoryIngest, objectMapper)
            .start("pi-" + UUID.randomUUID(), "testCases", bart, T0)
            .openUser("form-1", "Task_Form", "case-form", null, bart)
            .apply();
  }

  @Test
  void theRecordDraftIsDeletedBeforeTheCase() throws Exception {
    when(registryClient.deleteDraft("test-cases", draft))
        .thenReturn(RegistryClient.Deleted.DELETED);

    mockMvc
        .perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isNoContent());

    InOrder order = inOrder(registryClient, engineClient);
    order.verify(registryClient).deleteDraft("test-cases", draft);
    order.verify(engineClient).deleteProcessInstance(draft);
    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isTrue();
  }

  @Test
  void aSubmittedRecordMakesTheCaseNoDraft() throws Exception {
    when(registryClient.deleteDraft("test-cases", draft))
        .thenReturn(RegistryClient.Deleted.SUBMITTED);

    mockMvc
        .perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_a_draft"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void anUnreachableRegistryKeepsTheCase() throws Exception {
    when(registryClient.deleteDraft("test-cases", draft))
        .thenThrow(new RegistryException(RegistryException.Kind.UNAVAILABLE, "down"));

    mockMvc
        .perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("registry_unavailable"));

    verify(engineClient, never()).deleteProcessInstance(anyString());
    assertThat(caseHistoryRepository.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void anotherUserCannotDeleteTheRecord() throws Exception {
    mockMvc
        .perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", "lisa-" + UUID.randomUUID()))))
        .andExpect(status().isNotFound());

    verify(registryClient, never()).deleteDraft(anyString(), anyString());
  }
}
