package com.openregistry.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.documents.records.DocumentRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** What H2 cannot prove: the migrations and parallel requests on the database we run. */
@Testcontainers(disabledWithoutDocker = true)
class PostgresTest extends ApiTest {

  @Container @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.11-alpine3.24");

  private static final int REQUESTS = 8;
  private static final int ROUNDS = 10;

  private final Flyway flyway;
  private final JdbcTemplate jdbc;

  PostgresTest(
      RestTestClient client,
      DocumentRepository documents,
      MemoryFileStore files,
      Flyway flyway,
      JdbcTemplate jdbc) {
    super(client, documents, files);
    this.flyway = flyway;
    this.jdbc = jdbc;
  }

  @Test
  void everyMigrationIsApplied() {
    assertThat(flyway.info().current()).isNotNull();
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("PostgreSQL 17");
  }

  @Test
  void theDatabaseRefusesAnUnknownOwnerType() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into documents (id, owner_type, owner_id, category, filename,"
                        + " content_type, s3_key, created_by, request_key, created_at)"
                        + " values ('1', 'PLANET', 'x', 'c', 'f', 't', 'k', 'ENGINE', 'r', now())"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_documents_owner_type");
  }

  @Test
  void parallelRequestsForOneUploadFileOneDocument() throws Exception {
    for (int round = 0; round < ROUNDS; round++) {
      String key = "pending/bart/" + round + "/id.pdf";
      files.put(key, "application/pdf", new byte[] {1});
      Map<String, Object> request =
          Map.of(
              "owner", owner("case", "c-" + round),
              "pendingKey", key,
              "category", "applicant-id-document",
              "filename", "id.pdf",
              "contentType", "application/pdf");
      assertThat(inParallel(() -> id(post(ENGINE, "/v1/uploads/file", request)))).hasSize(1);
    }
    assertThat(documents.count()).isEqualTo(ROUNDS);
    assertThat(files.keys()).hasSize(ROUNDS).allMatch(k -> k.startsWith("process/"));
  }

  @Test
  void parallelRequestsForOneCertificateFileOneDocumentAndOneFile() throws Exception {
    for (int round = 0; round < ROUNDS; round++) {
      Map<String, Object> request =
          Map.of(
              "owner", owner("case", "c-" + round),
              "category", "generated-certificate",
              "filename", "cert.pdf",
              "contentType", "application/pdf",
              "base64", "AQI=");
      assertThat(inParallel(() -> id(post(BACKEND, "/v1/documents/store", request)))).hasSize(1);
    }
    assertThat(documents.count()).isEqualTo(ROUNDS);
    assertThat(files.keys()).hasSize(ROUNDS);
  }

  @Test
  void parallelImportsOfARecordWhoseRequestKeyIsTakenAllSucceed() throws Exception {
    for (int round = 0; round < ROUNDS; round++) {
      String caseId = "c-" + round;
      post(BACKEND, "/v1/documents/import", old("first-" + round, caseId))
          .expectStatus()
          .isCreated();
      Map<String, Object> second = old("second-" + round, caseId);
      assertThat(inParallel(() -> id(post(BACKEND, "/v1/documents/import", second))))
          .containsExactly("second-" + round);
    }
    assertThat(documents.count()).isEqualTo(2 * ROUNDS);
  }

  private static Map<String, Object> old(String id, String caseId) {
    return Map.of(
        "id", id,
        "owner", owner("case", caseId),
        "category", "applicant-id-document",
        "filename", "id.pdf",
        "contentType", "application/pdf",
        "s3Key", "process/" + caseId + "/7/id.pdf",
        "createdAt", "2026-12-28T10:15:30Z");
  }

  /** The different answers. */
  private static List<String> inParallel(Callable<String> request) throws Exception {
    try (ExecutorService pool = Executors.newFixedThreadPool(REQUESTS)) {
      List<Callable<String>> calls = new ArrayList<>();
      for (int i = 0; i < REQUESTS; i++) {
        calls.add(request);
      }
      List<String> answers = new ArrayList<>();
      for (Future<String> answer : pool.invokeAll(calls)) {
        assertThat(answer.get()).isNotNull();
        answers.add(answer.get());
      }
      return answers.stream().distinct().toList();
    }
  }
}
