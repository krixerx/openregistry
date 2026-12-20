package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** A store step the engine retries files one document per case and system category. */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.internal-task-token=" + ServerUploadRepeatTest.TOKEN)
class ServerUploadRepeatTest {

  static final String TOKEN = "test-internal-token";

  @Autowired MockMvc mvc;
  @Autowired DocumentRepository documents;
  @Autowired ObjectMapper json;
  @MockitoBean S3Client s3;
  @MockitoBean S3Presigner presigner;

  private String upload(String pi, String category) throws Exception {
    String body =
        """
        {"processInstanceId":"%s","filename":"invoice.pdf","contentType":"application/pdf",
         "category":"%s","base64":"%s"}
        """
            .formatted(pi, category, Base64.getEncoder().encodeToString("%PDF-1".getBytes()));
    String answer =
        mvc.perform(
                post("/api/internal/documents/server-upload")
                    .header("X-Internal-Token", TOKEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return json.readTree(answer).path("attachmentId").asString();
  }

  @Test
  void aRepeatAnswersTheSameAttachmentAndLeavesOneRow() throws Exception {
    String pi = "pi-" + UUID.randomUUID();

    String first = upload(pi, "generated-approval-pdf");
    String again = upload(pi, "generated-approval-pdf");

    assertThat(again).isEqualTo(first);
    assertThat(documents.findByProcessInstanceIdOrderByCreatedAtAsc(pi))
        .extracting(Document::getId)
        .containsExactly(first);
    verify(s3, times(1)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
  }

  @Test
  void anotherSystemCategoryOfTheSameCaseIsItsOwnDocument() throws Exception {
    String pi = "pi-" + UUID.randomUUID();

    String approval = upload(pi, "generated-approval-pdf");
    String certificate = upload(pi, "generated-certificate");

    assertThat(certificate).isNotEqualTo(approval);
    assertThat(documents.findByProcessInstanceIdOrderByCreatedAtAsc(pi)).hasSize(2);
  }
}
