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
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * Deleting a draft of a service with a case record: the record's draft row goes first, and a record
 * that cannot be deleted keeps the case.
 */
@SpringBootTest(
    properties = {
      "app.forms.locations=classpath*:forms-test/*.yaml",
      "app.forms.policies=classpath*:forms-test/*-policy.json",
      "app.forms.schemas=classpath*:forms-test/schemas/*.json"
    })
@AutoConfigureMockMvc
class DraftCaseRecordTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired CaseHistoryRepository cases;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean RegistryClient registry;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private String bart;
  private String draft;

  @BeforeEach
  void setUp() {
    bart = "bart-" + UUID.randomUUID();
    draft =
        new CaseFixtures(ingest, json)
            .start("pi-" + UUID.randomUUID(), "testCases", bart, T0)
            .openUser("form-1", "Task_Form", "case-form", null, bart)
            .apply();
  }

  @Test
  void theRecordDraftIsDeletedBeforeTheCase() throws Exception {
    when(registry.deleteDraft("test-cases", draft)).thenReturn(RegistryClient.Deleted.DELETED);

    mvc.perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isNoContent());

    InOrder order = inOrder(registry, engine);
    order.verify(registry).deleteDraft("test-cases", draft);
    order.verify(engine).deleteProcessInstance(draft);
    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isTrue();
  }

  @Test
  void aSubmittedRecordMakesTheCaseNoDraft() throws Exception {
    when(registry.deleteDraft("test-cases", draft)).thenReturn(RegistryClient.Deleted.SUBMITTED);

    mvc.perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("not_a_draft"));

    verify(engine, never()).deleteProcessInstance(anyString());
    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void anUnreachableRegistryKeepsTheCase() throws Exception {
    when(registry.deleteDraft("test-cases", draft))
        .thenThrow(new RegistryException(RegistryException.Kind.UNAVAILABLE, "down"));

    mvc.perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", bart))))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("registry_unavailable"));

    verify(engine, never()).deleteProcessInstance(anyString());
    assertThat(cases.findById(draft).orElseThrow().isDeleted()).isFalse();
  }

  @Test
  void anotherUserCannotDeleteTheRecord() throws Exception {
    mvc.perform(
            delete("/api/cases/{pi}", draft)
                .with(jwt().jwt(j -> j.claim("preferred_username", "lisa-" + UUID.randomUUID()))))
        .andExpect(status().isNotFound());

    verify(registry, never()).deleteDraft(anyString(), anyString());
  }
}
