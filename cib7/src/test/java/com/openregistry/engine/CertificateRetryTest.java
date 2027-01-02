package com.openregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Blob;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.runtime.Job;
import org.cibseven.bpm.engine.variable.Variables;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A step that fails after a certificate is issued is retried with the same token, and a failed
 * email leaves the certificate and outcome alone.
 */
@Tag("pack")
@SpringBootTest(
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "FRONTEND_BASE_URL=https://portal.example"
    })
@ActiveProfiles("test")
class CertificateRetryTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String MAIL = "/api/v1/integrations/mail-send";
  private static final String CREATE = "/v1/documents";

  /** A token per case, made on the first call and kept. */
  private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

  private static final List<String> CALLS = new CopyOnWriteArrayList<>();
  private static final List<JsonNode> CREATED = new CopyOnWriteArrayList<>();
  private static final AtomicInteger FAILURES = new AtomicInteger();
  private static volatile String failing = "";
  private static volatile int failure = 500;
  private static final HttpServer SERVER = start();

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @Autowired private JdbcTemplate jdbcTemplate;

  @DynamicPropertySource
  static void outbound(DynamicPropertyRegistry registry) {
    String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
    registry.add("PATCHBAY_URL", () -> base);
    registry.add("BACKEND_URL", () -> base);
    registry.add("REGISTRY_URL", () -> base);
    registry.add("DOCUMENTS_URL", () -> base);
  }

  @AfterAll
  static void stop() {
    SERVER.stop(0);
  }

  @BeforeEach
  void reset() {
    failure = 500;
    TOKENS.clear();
    CALLS.clear();
    CREATED.clear();
  }

  @ParameterizedTest
  @ValueSource(strings = {"vehicleRegistration", "businessRegistration"})
  void aRetryAfterAFailureCreatesTheCertificateWithTheFirstToken(String process) {
    failing = CREATE;
    FAILURES.set(1);
    String id = caseAtIssuing(process);

    assertThatThrownBy(() -> runNextJob(id));
    String first = TOKENS.get(id);
    assertThat(first).isNotNull();
    assertThat(processEngine.getRuntimeService().getVariables(id))
        .doesNotContainKey("certificateNumber");

    runNextJob(id);

    assertThat(TOKENS).containsExactly(Map.entry(id, first));
    assertThat(CALLS.stream().filter("/rpc/issue_certificate"::equals)).hasSize(2);
    assertThat(tokenOf(CREATED.getLast())).isEqualTo(first);
    assertThat(CREATED.getLast().path("owner").path("id").asString()).isEqualTo(id);
    assertThat(CALLS.getLast()).isEqualTo(CREATE);
    assertThat(processEngine.getRuntimeService().getVariables(id))
        .containsEntry("certificateDocumentId", "doc-1")
        .doesNotContainKey("certificateToken");
    assertThat(certificateEvents(id)).as("the backend is told once").containsExactly("doc-1");
    assertThat(nextJob(id)).as("the case waits to record its outcome").isNotNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"vehicleRegistration", "businessRegistration"})
  void noTableKeepsTheTokenOrTheRequest(String process) {
    FAILURES.set(0);
    String id = caseAtIssuing(process);
    runNextJob(id);

    assertThat(columnsHolding("doc-1")).contains("ACT_RU_VARIABLE.TEXT_");
    assertThat(columnsHolding(TOKENS.get(id))).isEmpty();
    assertThat(columnsHolding("\"issuedOn\": \"2026-12-23\"")).isEmpty();
  }

  /** The document service answers 400, 403 or 409 to a request it refuses, 503 while it is away. */
  @ParameterizedTest
  @ValueSource(ints = {400, 403, 409, 503})
  void aRefusedCertificateBecomesAnIncidentAtTheIssuingStep(int status) {
    failing = CREATE;
    failure = status;
    FAILURES.set(Integer.MAX_VALUE);
    String id = caseAtIssuing("vehicleRegistration");

    int attempts = nextJob(id).getRetries();
    for (int i = 0; i < attempts; i++) {
      assertThatThrownBy(() -> runNextJob(id));
    }

    assertThat(processEngine.getRuntimeService().createIncidentQuery().processInstanceId(id).list())
        .singleElement()
        .satisfies(i -> assertThat(i.getActivityId()).isEqualTo("Task_IssueCertificate"));
    assertThat(processEngine.getRuntimeService().getVariables(id))
        .doesNotContainKeys("certificateNumber", "certificateDocumentId");
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, Task_GeneratePdf, vehicle-fee-invoice",
    "businessRegistration, Task_GenerateFeeInvoicePdf, business-fee-invoice"
  })
  void aFailedInvoiceEmailIsRetriedWithoutCreatingTheInvoiceAgain(
      String process, String task, String template) {
    failing = MAIL;
    FAILURES.set(1);
    String id = caseAt(process, task);

    runNextJob(id);
    assertThatThrownBy(() -> runNextJob(id));
    runNextJob(id);

    assertThat(CREATED)
        .singleElement()
        .satisfies(r -> assertThat(r.path("template").asString()).isEqualTo(template));
    assertThat(CALLS.stream().filter(MAIL::equals)).hasSize(2);
    assertThat(processEngine.getRuntimeService().getVariables(id))
        .containsEntry("invoiceDocumentId", "doc-1");
    assertThat(processEngine.getRuntimeService().getActiveActivityIds(id))
        .containsExactly("Task_WaitForPayment");
  }

  @Test
  void twoCasesGetDifferentTokens() {
    FAILURES.set(0);
    runNextJob(caseAtIssuing("vehicleRegistration"));
    runNextJob(caseAtIssuing("vehicleRegistration"));

    assertThat(CREATED.stream().map(CertificateRetryTest::tokenOf).distinct()).hasSize(2);
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, /rpc/update_vehicle_applications",
    "businessRegistration, /rpc/update_business_applications"
  })
  void aFailingCertificateEmailLeavesTheCertificateAndTheOutcome(
      String process, String recordOutcome) {
    failing = MAIL;
    FAILURES.set(Integer.MAX_VALUE);
    String id = caseAtIssuing(process);
    runNextJob(id);
    runNextJob(id);
    assertThat(CALLS).endsWith(recordOutcome).doesNotContain(MAIL);

    int attempts = nextJob(id).getRetries();
    for (int i = 0; i < attempts; i++) {
      assertThatThrownBy(() -> runNextJob(id));
    }

    assertThat(nextJob(id).getRetries()).isZero();
    assertThat(processEngine.getRuntimeService().createIncidentQuery().processInstanceId(id).list())
        .singleElement()
        .satisfies(
            incident -> {
              assertThat(incident.getIncidentType()).isEqualTo("failedJob");
              assertThat(incident.getActivityId()).isEqualTo("Task_SendCertificateEmail");
            });
    assertThat(CALLS.stream().filter(MAIL::equals)).hasSize(attempts);
    assertThat(CALLS.stream().filter(CREATE::equals)).hasSize(1);
    assertThat(CALLS.stream().filter(recordOutcome::equals)).hasSize(1);
    assertThat(processEngine.getRuntimeService().getVariables(id))
        .containsEntry("certificateDocumentId", "doc-1");

    FAILURES.set(0);
    runNextJob(id);

    assertThat(
            processEngine
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(id)
                .count())
        .as("the case ends once the mail goes out")
        .isZero();
    assertThat(CALLS.stream().filter(CREATE::equals)).hasSize(1);
  }

  private List<String> certificateEvents(String id) {
    return jdbcTemplate
        .queryForList(
            "select payload from or_case_event_outbox where process_instance_id = ? order by seq",
            String.class,
            id)
        .stream()
        .map(JSON::readTree)
        .filter(e -> "certificateDocumentId".equals(e.path("name").asString()))
        .map(e -> e.path("value").asString())
        .toList();
  }

  private static String tokenOf(JsonNode request) {
    return request.path("data").path("certificate").path("token").asString();
  }

  /** Searches text and byte columns of every table. */
  private List<String> columnsHolding(String text) {
    List<String> holding = new ArrayList<>();
    for (String table :
        jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'PUBLIC'",
            String.class)) {
      jdbcTemplate.query(
          "SELECT * FROM \"" + table + "\"",
          row -> {
            for (int i = 1; i <= row.getMetaData().getColumnCount(); i++) {
              Object raw = row.getObject(i);
              String value =
                  raw instanceof byte[] || raw instanceof Blob
                      ? new String(row.getBytes(i), StandardCharsets.ISO_8859_1)
                      : row.getString(i);
              if (value != null && value.contains(text)) {
                holding.add(table + "." + row.getMetaData().getColumnName(i));
              }
            }
          });
    }
    return holding;
  }

  private String caseAtIssuing(String process) {
    return caseAt(process, "Task_IssueCertificate");
  }

  private String caseAt(String process, String activity) {
    return processEngine
        .getRuntimeService()
        .createProcessInstanceByKey(process)
        .startBeforeActivity(activity)
        .setVariables(
            Variables.createVariables()
                .putValue("initiator", "bart")
                .putValue("vehicleMake", "Škoda")
                .putValue("vehicleModel", "Octavia")
                .putValue("objectId", "TMBJC23456789012X")
                .putValue("vehicleYear", 2021)
                .putValue("price", 3000.0)
                .putValue("stateFee", 25.0)
                .putValue("applicantHasEmail", true))
        .execute()
        .getId();
  }

  private void runNextJob(String id) {
    processEngine.getManagementService().executeJob(nextJob(id).getId());
  }

  private Job nextJob(String id) {
    return processEngine
        .getManagementService()
        .createJobQuery()
        .processInstanceId(id)
        .singleResult();
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", CertificateRetryTest::answer);
      server.start();
      return server;
    } catch (IOException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private static void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
    CALLS.add(path);
    if (path.equals(CREATE)) {
      CREATED.add(request);
    }
    int status = 200;
    String body;
    if (path.equals(failing) && FAILURES.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
      status = failure;
      body = "{}";
    } else {
      body =
          switch (path) {
            case "/rpc/issue_certificate" ->
                """
                {"token": "%s", "number": "%s", "issuedOn": "2026-12-23"}"""
                    .formatted(
                        TOKENS.computeIfAbsent(
                            request.path("case_id").asString(),
                            k -> UUID.randomUUID().toString().replace("-", "").substring(0, 22)),
                        request.path("row").path("number").asString());
            case CREATE -> "{\"id\": \"doc-1\"}";
            default ->
                """
                {"caseId": "stub", "companyName": "Näidis OÜ", "shareCapital": 2500, "age": 34,
                 "firstName": "Ants", "lastName": "Avaldaja"}""";
          };
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
