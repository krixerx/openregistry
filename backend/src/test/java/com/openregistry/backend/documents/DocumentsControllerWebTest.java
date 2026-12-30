package com.openregistry.backend.documents;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.documents.DocumentServiceClient.DownloadUrl;
import com.openregistry.backend.documents.DocumentServiceClient.UploadLink;
import com.openregistry.backend.documents.StoredDocument.Owner;
import com.openregistry.backend.security.CaseAccessService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/**
 * The documents API without security filters: whose documents a caller gets, and how refusals and
 * failures of the document service are answered.
 */
@WebMvcTest(controllers = DocumentsController.class)
@AutoConfigureMockMvc(addFilters = false)
class DocumentsControllerWebTest {

  private static final String PI = "pi-42";
  private static final String USER = "lisa";
  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mvc;
  @MockitoBean DocumentServiceClient documents;
  @MockitoBean CaseAccessService caseAccess;

  @BeforeEach
  void signIn() {
    when(caseAccess.callerUsername()).thenReturn(USER);
  }

  private static StoredDocument document(String id, String pi, Instant createdAt) {
    return new StoredDocument(
        id,
        new Owner("case", pi),
        "applicant-id-document",
        id + ".png",
        "image/png",
        USER,
        null,
        createdAt);
  }

  private static ResponseStatusException serviceDown() {
    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Nested
  class UploadUrl {

    private static final String BODY =
        "{\"filename\":\"cv.pdf\",\"contentType\":\"application/pdf\",\"size\":10}";

    private MockHttpServletRequestBuilder request(String body) {
      return post("/api/documents/upload-url")
          .contentType(MediaType.APPLICATION_JSON)
          .content(body);
    }

    @Test
    void theLinkIsForTheCaller() throws Exception {
      when(documents.uploadLink(USER, "cv.pdf", "application/pdf", 10))
          .thenReturn(
              new UploadLink(
                  "pending/lisa/u-1/cv.pdf",
                  "http://localhost:9000/signed-put",
                  Map.of("Content-Type", "application/pdf"),
                  300));

      mvc.perform(request(BODY))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.key").value("pending/lisa/u-1/cv.pdf"))
          .andExpect(jsonPath("$.url").value("http://localhost:9000/signed-put"))
          .andExpect(jsonPath("$.headers['Content-Type']").value("application/pdf"))
          .andExpect(jsonPath("$.expiresIn").value(300));
    }

    /** A page opened before a deployment still sends it. */
    @Test
    void theScopeOfAnOlderPortalIsIgnored() throws Exception {
      when(documents.uploadLink(USER, "cv.pdf", "application/pdf", 10))
          .thenReturn(new UploadLink("k", "http://localhost:9000/signed-put", Map.of(), 300));

      mvc.perform(request(BODY.replace("}", ",\"scope\":\"pending\"}"))).andExpect(status().isOk());
    }

    @Test
    void aMissingFieldIs400() throws Exception {
      mvc.perform(request("{\"contentType\":\"application/pdf\",\"size\":10}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("filename and contentType are required."));
      verifyNoInteractions(documents);
    }

    @Test
    void theServicesRefusalIsPassedOn() throws Exception {
      when(documents.uploadLink(anyString(), anyString(), anyString(), anyLong()))
          .thenThrow(new DocumentRefusedException("size must be between 1 and 1024 bytes."));

      mvc.perform(request(BODY))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("bad_request"))
          .andExpect(jsonPath("$.message").value("size must be between 1 and 1024 bytes."));
    }

    @Test
    void unauthenticatedCallerIs401() throws Exception {
      when(caseAccess.callerUsername()).thenReturn(null);
      mvc.perform(request(BODY))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("no_user"));
      verifyNoInteractions(documents);
    }
  }

  @Nested
  class Stage {

    private static final String BODY =
        "{\"filename\":\"id.png\",\"contentType\":\"image/png\","
            + "\"category\":\"applicant-id-document\",\"base64\":\"AAAA\"}";

    private MockHttpServletRequestBuilder request(String body) {
      return post("/api/documents/stage").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void theFileIsStagedForTheCaller() throws Exception {
      when(documents.stage(USER, "id.png", "image/png", "applicant-id-document", "AAAA"))
          .thenReturn("pending/lisa/u-1/id.png");

      mvc.perform(request(BODY))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.pendingKey").value("pending/lisa/u-1/id.png"))
          .andExpect(jsonPath("$.filename").value("id.png"))
          .andExpect(jsonPath("$.contentType").value("image/png"));
    }

    @Test
    void theServicesRefusalIsPassedOn() throws Exception {
      when(documents.stage(any(), any(), any(), any(), any()))
          .thenThrow(
              new DocumentRefusedException("category must be one that an applicant may upload."));

      mvc.perform(request(BODY))
          .andExpect(status().isBadRequest())
          .andExpect(
              jsonPath("$.message").value("category must be one that an applicant may upload."));
    }

    @Test
    void unauthenticatedCallerIs401() throws Exception {
      when(caseAccess.callerUsername()).thenReturn(null);
      mvc.perform(request(BODY))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("no_user"));
      verifyNoInteractions(documents);
    }
  }

  @Nested
  class Lists {

    @Test
    void aForeignCaseIs404() throws Exception {
      when(caseAccess.canAccessCase(PI)).thenReturn(false);

      mvc.perform(get("/api/documents/{pi}", PI))
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("not_found"))
          .andExpect(jsonPath("$.message").value("No such case."));
      verifyNoInteractions(documents);
    }

    @Test
    void aCasesDocumentsKeepTheServicesOrder() throws Exception {
      when(caseAccess.canAccessCase(PI)).thenReturn(true);
      when(documents.ofCases(List.of(PI)))
          .thenReturn(List.of(document("a", PI, T0), document("b", PI, T0.plusSeconds(1))));

      mvc.perform(get("/api/documents/{pi}", PI))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(2))
          .andExpect(jsonPath("$[0].id").value("a"))
          .andExpect(jsonPath("$[0].category").value("applicant-id-document"))
          .andExpect(jsonPath("$[0].uploaderUserId").value(USER))
          .andExpect(jsonPath("$[0].createdAt").value("2026-11-01T08:00:00Z"))
          .andExpect(jsonPath("$[1].id").value("b"));
    }

    @Test
    void theCallersDocumentsAreThoseOfTheirCasesNewestFirst() throws Exception {
      when(caseAccess.ownCaseIds()).thenReturn(List.of(PI, "pi-43"));
      when(documents.ofCases(List.of(PI, "pi-43")))
          .thenReturn(
              List.of(document("old", PI, T0), document("new", "pi-43", T0.plusSeconds(1))));

      mvc.perform(get("/api/documents/mine"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(2))
          .andExpect(jsonPath("$[0].id").value("new"))
          .andExpect(jsonPath("$[0].processInstanceId").value("pi-43"))
          .andExpect(jsonPath("$[1].id").value("old"));
    }

    @Test
    void aCallerWithoutCasesGetsAnEmptyListAndNoQuery() throws Exception {
      when(caseAccess.ownCaseIds()).thenReturn(List.of());

      mvc.perform(get("/api/documents/mine"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(0));
      verifyNoInteractions(documents);
    }

    @Test
    void aServiceThatIsDownIs503AndNoEmptyList() throws Exception {
      when(caseAccess.canAccessCase(PI)).thenReturn(true);
      when(caseAccess.ownCaseIds()).thenReturn(List.of(PI));
      when(documents.ofCases(any())).thenThrow(serviceDown());

      for (String path : List.of("/api/documents/" + PI, "/api/documents/mine")) {
        mvc.perform(get(path))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("service_unavailable"));
      }
    }
  }

  @Nested
  class Download {

    private static final String PATH = "/api/documents/attachments/{aid}/download-url";

    @Test
    void anUnknownAForeignAndACaselessDocumentAnswerTheSame404() throws Exception {
      when(documents.find("nope")).thenReturn(Optional.empty());
      when(documents.find("foreign")).thenReturn(Optional.of(document("foreign", PI, T0)));
      when(documents.find("personal"))
          .thenReturn(
              Optional.of(
                  new StoredDocument(
                      "personal", new Owner("person", PI), "c", "f", "image/png", null, null, T0)));

      for (String id : List.of("nope", "foreign", "personal")) {
        mvc.perform(get(PATH, id))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("not_found"))
            .andExpect(jsonPath("$.message").value("No such attachment."));
      }
      verify(documents, never()).downloadLink(any());
    }

    @Test
    void aDocumentOfAPersonIsNotOpenedByARightToACaseWithThatId() throws Exception {
      when(caseAccess.canAccessCase(any())).thenReturn(true);
      when(documents.find("personal"))
          .thenReturn(
              Optional.of(
                  new StoredDocument(
                      "personal", new Owner("person", PI), "c", "f", "image/png", null, null, T0)));

      mvc.perform(get(PATH, "personal")).andExpect(status().isNotFound());
      verify(documents, never()).downloadLink(any());
    }

    @Test
    void theOwnersDocumentGetsALink() throws Exception {
      when(caseAccess.canAccessCase(PI)).thenReturn(true);
      when(documents.find("a")).thenReturn(Optional.of(document("a", PI, T0)));
      when(documents.downloadLink("a"))
          .thenReturn(Optional.of(new DownloadUrl("http://localhost:9000/signed-get", 60)));

      mvc.perform(get(PATH, "a"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.url").value("http://localhost:9000/signed-get"))
          .andExpect(jsonPath("$.expiresIn").value(60));
    }

    @Test
    void aServiceThatIsDownIs503AndNotNotFound() throws Exception {
      when(documents.find("a")).thenThrow(serviceDown());
      mvc.perform(get(PATH, "a")).andExpect(status().isServiceUnavailable());
    }
  }
}
