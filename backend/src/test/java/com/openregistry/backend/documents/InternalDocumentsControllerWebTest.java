package com.openregistry.backend.documents;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.notifications.Notifications;
import com.openregistry.backend.security.CaseAccessService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The engine's document endpoints without security filters. The engine's input is still checked: a
 * pending key must belong to someone who worked on the case.
 */
@WebMvcTest(controllers = InternalDocumentsController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(InternalDocumentsControllerWebTest.Transactions.class)
class InternalDocumentsControllerWebTest {

  private static final String PI = "pi-42";

  private static final String REFUSAL =
      "pendingKey must live under the pending/ prefix of the case initiator, the civil servant who"
          + " started it for its owner, or a user who completed one of its tasks.";

  /** The web slice has no database. */
  @TestConfiguration
  static class Transactions {
    @Bean
    TransactionTemplate transactions() {
      return new TransactionTemplate(mock(PlatformTransactionManager.class));
    }
  }

  @Autowired MockMvc mvc;
  @MockitoBean DocumentServiceClient documents;
  @MockitoBean CaseAccessService caseAccess;
  @MockitoBean Notifications notifications;

  @BeforeEach
  void lisaStartedTheCase() {
    when(caseAccess.starterOf(PI)).thenReturn("lisa");
    when(documents.fileUpload(any(), any(), any(), any(), any())).thenReturn("doc-1");
  }

  private ResultActions move(String pendingKey) throws Exception {
    return mvc.perform(
        post("/api/internal/documents/move-pending")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"pendingKey":"%s","processInstanceId":"%s","filename":"id.png",
                 "contentType":"image/png","category":"applicant-id-document"}
                """
                    .formatted(pendingKey, PI)));
  }

  private ResultActions upload() throws Exception {
    return mvc.perform(
        post("/api/internal/documents/server-upload")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"processInstanceId":"%s","filename":"approval.pdf",
                 "contentType":"application/pdf","category":"generated-approval-pdf",
                 "base64":"AAAA"}
                """
                    .formatted(PI)));
  }

  private void assertFiled(String pendingKey) throws Exception {
    move(pendingKey)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attachmentId").value("doc-1"));
    verify(documents).fileUpload(PI, pendingKey, "applicant-id-document", "id.png", "image/png");
  }

  private void assertRefused(String pendingKey) throws Exception {
    move(pendingKey)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value(REFUSAL));
    verifyNoInteractions(documents);
  }

  @Test
  void theInitiatorsUploadIsFiledOnTheCase() throws Exception {
    assertFiled("pending/lisa/u-1/id.png");
  }

  @Test
  void theUploadOfAUserWhoCompletedATaskIsFiled() throws Exception {
    when(caseAccess.completedStepAssignees(PI)).thenReturn(Set.of("homer"));
    assertFiled("pending/homer/u-1/id.png");
  }

  @Test
  void theUploadOfTheCivilServantWhoStartedAnAssistedCaseIsFiled() throws Exception {
    when(caseAccess.assistedByOf(PI)).thenReturn("homer");
    assertFiled("pending/homer/u-1/id.png");
  }

  @Test
  void theUploadOfAUserWhoNeverActedOnTheCaseIsRefused() throws Exception {
    when(caseAccess.completedStepAssignees(PI)).thenReturn(Set.of("homer"));
    for (String key :
        List.of(
            "pending/marge/u-1/id.png",
            "pending/lisa/../marge/id.png",
            "process/pi-1/u-1/id.png")) {
      assertRefused(key);
    }
  }

  @Test
  void anUnknownCaseIsRefused() throws Exception {
    when(caseAccess.starterOf(PI)).thenReturn(null);
    assertRefused("pending/lisa/u-1/id.png");
  }

  @Test
  void aGeneratedDocumentIsStoredOnTheCase() throws Exception {
    when(documents.store(PI, "generated-approval-pdf", "approval.pdf", "application/pdf", "AAAA"))
        .thenReturn("doc-2");
    upload().andExpect(status().isOk()).andExpect(jsonPath("$.attachmentId").value("doc-2"));
  }

  /** The engine repeats a 5xx, and makes an incident of a 400. */
  @Test
  void aRefusalIs400AndAFailureIs503() throws Exception {
    when(documents.fileUpload(any(), any(), any(), any(), any()))
        .thenThrow(new DocumentRefusedException("No such upload."));
    when(documents.store(any(), any(), any(), any(), any()))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

    move("pending/lisa/u-1/id.png")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("No such upload."));
    upload().andExpect(status().isServiceUnavailable());
  }
}
