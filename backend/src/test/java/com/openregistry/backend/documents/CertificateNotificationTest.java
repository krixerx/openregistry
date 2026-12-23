package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.engine.EngineClient;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** Filing a certificate tells the applicant once, however often and however parallel it is sent. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@TestPropertySource(properties = "app.internal-task-token=" + CertificateNotificationTest.TOKEN)
class CertificateNotificationTest {

  static final String TOKEN = "test-internal-token";
  private static final String CERTIFICATE = "generated-certificate";

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper json;
  @Autowired ApplicationEvents events;
  @MockitoSpyBean DocumentRepository documents;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3;
  @MockitoBean S3Presigner presigner;

  private final String pi = "pi-" + UUID.randomUUID();

  private MockHttpServletResponse send(String category) throws Exception {
    return mvc.perform(
            post("/api/internal/documents/server-upload")
                .header("X-Internal-Token", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"processInstanceId":"%s","filename":"c.pdf","contentType":"application/pdf",
                     "category":"%s","base64":"JVBERg=="}
                    """
                        .formatted(pi, category)))
        .andReturn()
        .getResponse();
  }

  private String upload(String category) throws Exception {
    MockHttpServletResponse response = send(category);
    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    return json.readTree(response.getContentAsString()).path("attachmentId").asString();
  }

  /** Kind and source of the case's notifications. */
  private List<String> notifications() {
    return jdbc.queryForList(
        "select kind || ' ' || source_id from notifications where process_instance_id = ?",
        String.class,
        pi);
  }

  private long changes() {
    return events.stream(CaseChanged.class).filter(c -> c.processInstanceId().equals(pi)).count();
  }

  @Test
  void aRepeatedUploadGivesOneNotification() throws Exception {
    String id = upload(CERTIFICATE);
    assertThat(upload(CERTIFICATE)).isEqualTo(id);

    assertThat(notifications()).containsExactly("certificate_issued " + id);
    assertThat(changes()).isEqualTo(1);
  }

  @Test
  void aParallelUploadGivesOneDocumentAndOneNotification() throws Exception {
    CountDownLatch bothStoring = new CountDownLatch(2);
    when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
        .thenAnswer(
            call -> {
              bothStoring.countDown();
              assertThat(bothStoring.await(5, TimeUnit.SECONDS)).isTrue();
              return null;
            });
    String one;
    String two;
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      Future<String> first = pool.submit(() -> upload(CERTIFICATE));
      Future<String> second = pool.submit(() -> upload(CERTIFICATE));
      one = first.get();
      two = second.get();
    }

    assertThat(one).isEqualTo(two);
    assertThat(documents.findByProcessInstanceIdOrderByCreatedAtAsc(pi)).hasSize(1);
    assertThat(notifications()).containsExactly("certificate_issued " + one);
    verify(s3, times(1)).deleteObject(any(DeleteObjectRequest.class));
  }

  @Test
  void anotherDocumentNotifiesNobodyButIsAChange() throws Exception {
    upload("generated-approval-pdf");

    assertThat(notifications()).isEmpty();
    assertThat(changes()).isEqualTo(1);
  }

  @Test
  void aFailedDocumentInsertLeavesNoNotification() throws Exception {
    doThrow(new DataAccessResourceFailureException("db down"))
        .when(documents)
        .saveAndFlush(any(Document.class));

    assertThat(send(CERTIFICATE).getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());

    assertThat(notifications()).isEmpty();
    assertThat(changes()).isZero();
  }

  @Test
  void aRetryFillsInAMissingNotification() throws Exception {
    String id = upload(CERTIFICATE);
    assertThat(jdbc.update("delete from notifications where process_instance_id = ?", pi))
        .isEqualTo(1);

    assertThat(upload(CERTIFICATE)).isEqualTo(id);

    assertThat(notifications()).containsExactly("certificate_issued " + id);
    assertThat(changes()).isEqualTo(2);
  }
}
