package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The applicant is told of a certificate once, however often it is filed, also in parallel. */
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
  @MockitoBean DocumentServiceClient documents;
  @MockitoBean EngineClient engine;

  private final String pi = "pi-" + UUID.randomUUID();

  /** The service answers a repeat with the document it has. */
  @BeforeEach
  void oneDocumentPerCaseAndCategory() {
    when(documents.store(any(), any(), any(), any(), any()))
        .thenAnswer(call -> "doc-" + call.getArgument(1) + "-" + call.getArgument(0));
  }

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
  }

  @Test
  void aParallelUploadGivesOneNotification() throws Exception {
    CountDownLatch bothStored = new CountDownLatch(2);
    when(documents.store(any(), any(), any(), any(), any()))
        .thenAnswer(
            call -> {
              bothStored.countDown();
              assertThat(bothStored.await(5, TimeUnit.SECONDS)).isTrue();
              return "doc-1";
            });
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      Future<String> first = pool.submit(() -> upload(CERTIFICATE));
      Future<String> second = pool.submit(() -> upload(CERTIFICATE));
      assertThat(first.get()).isEqualTo(second.get());
    }

    assertThat(notifications()).containsExactly("certificate_issued doc-1");
  }

  @Test
  void anotherDocumentNotifiesNobodyButIsAChange() throws Exception {
    upload("generated-approval-pdf");

    assertThat(notifications()).isEmpty();
    assertThat(changes()).isEqualTo(1);
  }

  @Test
  void aServiceThatIsDownLeavesNoNotification() throws Exception {
    when(documents.store(any(), any(), any(), any(), any()))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

    assertThat(send(CERTIFICATE).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());

    assertThat(notifications()).isEmpty();
    assertThat(changes()).isZero();
  }

  @Test
  void aRepeatFillsInAMissingNotificationAndTellsTheOpenPages() throws Exception {
    String id = upload(CERTIFICATE);
    assertThat(jdbc.update("delete from notifications where process_instance_id = ?", pi))
        .isEqualTo(1);

    assertThat(upload(CERTIFICATE)).isEqualTo(id);

    assertThat(notifications()).containsExactly("certificate_issued " + id);
    assertThat(changes()).isEqualTo(2);
  }
}
