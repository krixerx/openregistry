package com.openregistry.backend.payment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.documents.DocumentServiceClient;
import com.openregistry.backend.documents.DocumentServiceClient.DownloadUrl;
import com.openregistry.backend.documents.StoredDocument;
import com.openregistry.backend.documents.StoredDocument.Owner;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.links.TestLinks;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The invoice link opens one document and nothing else (docs/security.md rule 3). */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.links.secret=" + TestLinks.SECRET)
class InvoiceLinkTest {

  private static final String INFO = "/api/public/invoices/{token}";
  private static final String DOWNLOAD = "/api/public/invoices/{token}/download";
  private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");
  private static final String GONE = "This invoice link is unknown or has expired.";

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean EngineClient engineClient;
  @MockitoBean DocumentServiceClient documentServiceClient;

  private final String pi = "pi-" + UUID.randomUUID();
  private CaseFixtures.Case started;

  @BeforeEach
  void aCaseWithAnInvoice() {
    started =
        new CaseFixtures(caseHistoryIngest, objectMapper)
            .start(pi, "vehicleRegistration", "bart", T0);
    when(documentServiceClient.ofCases(List.of(pi)))
        .thenReturn(
            List.of(
                document("doc-id", "applicant-id-document"),
                document("doc-invoice", "generated-approval-pdf"),
                document("doc-certificate", "generated-certificate")));
    when(documentServiceClient.downloadLink("doc-invoice"))
        .thenReturn(Optional.of(new DownloadUrl("https://files.example/invoice", 60)));
  }

  private StoredDocument document(String id, String category) {
    return new StoredDocument(
        id, new Owner("case", pi), category, id + ".pdf", "application/pdf", null, null, T0);
  }

  private String token() {
    return TestLinks.mint(pi, "applicant", "invoice", 0);
  }

  private void expectInvoice() throws Exception {
    mockMvc
        .perform(get(INFO, token()))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"processDefinitionKey": "vehicleRegistration",
                     "serviceName": "Vehicle registration state fee",
                     "filename": "doc-invoice.pdf", "createdAt": "2026-12-05T10:00:00Z"}
                    """,
                    org.springframework.test.json.JsonCompareMode.STRICT));
    mockMvc
        .perform(post(DOWNLOAD, token()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.url").value("https://files.example/invoice"))
        .andExpect(jsonPath("$.expiresIn").value(60));
  }

  private void expectUnknown(String token) throws Exception {
    for (var request : List.of(get(INFO, token), post(DOWNLOAD, token))) {
      mockMvc
          .perform(request)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("unknown_link"))
          .andExpect(jsonPath("$.message").value(GONE));
    }
  }

  @Test
  void opensTheInvoiceWithoutASignInAndWithoutTheEngine() throws Exception {
    started.apply();

    expectInvoice();

    verifyNoInteractions(engineClient);
  }

  @Test
  void readingTheLinkMakesNoDownloadAddress() throws Exception {
    started.apply();

    mockMvc.perform(get(INFO, token())).andExpect(status().isOk());

    verify(documentServiceClient, never()).downloadLink(anyString());
  }

  @Test
  void stillWorksAfterThePaymentAndTheEndOfTheCase() throws Exception {
    started.data("paymentReceived", "true").end(CaseHistory.COMPLETED, "EndEvent_1").apply();

    expectInvoice();
  }

  @Test
  void anExpiredChangedOrForeignTokenIsUnknown() throws Exception {
    started.apply();

    expectUnknown(TestLinks.mint(TestLinks.SECRET, pi, "applicant", "invoice", 0, 1_767_225_600L));
    expectUnknown(TestLinks.mint("not-the-secret", pi, "applicant", "invoice", 0, 4_102_444_800L));
    expectUnknown(token() + "x");
    expectUnknown("nonsense");
    verifyNoInteractions(documentServiceClient);
  }

  @Test
  void aPaymentOrConsentTokenIsUnknown() throws Exception {
    started.apply();

    expectUnknown(TestLinks.mint(pi, "applicant", "payment", 0));
    expectUnknown(TestLinks.mint(pi, "p1", "owner", 1));
    expectUnknown(TestLinks.mint(pi, "p1", "founder", 1));
    verifyNoInteractions(documentServiceClient);
  }

  @Test
  void aDeletedOrUnknownCaseIsUnknown() throws Exception {
    expectUnknown(token());

    started.apply();
    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    record.markDeleted(T0);
    caseHistoryRepository.saveAndFlush(record);
    expectUnknown(token());
  }

  @Test
  void aCaseWithoutAnInvoiceIsUnknown() throws Exception {
    started.apply();
    when(documentServiceClient.ofCases(any()))
        .thenReturn(List.of(document("doc-certificate", "generated-certificate")));

    expectUnknown(token());
  }

  @Test
  void aServiceThatIsDownIsNotAnUnknownLink() throws Exception {
    started.apply();
    when(documentServiceClient.ofCases(any()))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

    mockMvc.perform(get(INFO, token())).andExpect(status().isServiceUnavailable());
  }
}
