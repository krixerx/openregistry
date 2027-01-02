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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What H2 cannot prove: the migrations and parallel requests on the database we run. */
@Testcontainers(disabledWithoutDocker = true)
class PostgresTest extends ApiTest {

  @Container @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.11-alpine3.24");

  private static final RendererStub RENDERER = new RendererStub();
  private static final int REQUESTS = 8;
  private static final int ROUNDS = 10;

  private final Flyway flyway;
  private final JdbcTemplate jdbcTemplate;

  PostgresTest(
      RestTestClient restTestClient,
      DocumentRepository documentRepository,
      MemoryFileStore memoryFileStore,
      Flyway flyway,
      JdbcTemplate jdbcTemplate) {
    super(restTestClient, documentRepository, memoryFileStore);
    this.flyway = flyway;
    this.jdbcTemplate = jdbcTemplate;
  }

  @DynamicPropertySource
  static void renderer(DynamicPropertyRegistry properties) {
    RENDERER.register(properties);
    properties.add("app.portal-url", () -> "https://portal.example/");
  }

  @Test
  void everyMigrationIsApplied() {
    assertThat(flyway.info().current()).isNotNull();
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(jdbcTemplate.queryForObject("select version()", String.class))
        .startsWith("PostgreSQL 17");
  }

  @Test
  void theDatabaseRefusesAnUnknownOwnerType() {
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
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
      memoryFileStore.put(key, "application/pdf", new byte[] {1});
      Map<String, Object> request =
          Map.of(
              "owner", owner("case", "c-" + round),
              "pendingKey", key,
              "category", "applicant-id-document",
              "filename", "id.pdf",
              "contentType", "application/pdf");
      assertThat(inParallel(() -> id(post(ENGINE, "/v1/uploads/file", request)))).hasSize(1);
    }
    assertThat(documentRepository.count()).isEqualTo(ROUNDS);
    assertThat(memoryFileStore.keys()).hasSize(ROUNDS).allMatch(k -> k.startsWith("process/"));
  }

  @Test
  void parallelRequestsForOneCertificateFileOneDocumentAndOneFile() throws Exception {
    JsonMapper jsonMapper = new JsonMapper();
    ObjectNode certificate =
        Examples.all().stream()
            .filter(e -> e.name().equals("vehicle-certificate.short"))
            .findFirst()
            .orElseThrow()
            .request();
    certificate.remove(List.of("texts", "pages"));
    for (int round = 0; round < ROUNDS; round++) {
      JsonNode request =
          certificate.deepCopy().set("owner", jsonMapper.valueToTree(owner("case", "c-" + round)));
      assertThat(inParallel(() -> id(post(ENGINE, "/v1/documents", request)))).hasSize(1);
    }
    assertThat(documentRepository.count()).isEqualTo(ROUNDS);
    assertThat(memoryFileStore.keys()).hasSize(ROUNDS);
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
