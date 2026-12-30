package com.openregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.engine.documents.QrSvg;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.runtime.Job;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Cases started before the switch to the document service still get their invoice and certificate.
 * {@code legacy-cases/} holds the process models they run on (design D15 of add-document-service).
 */
@Tag("pack")
@SpringBootTest(
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "FRONTEND_BASE_URL=https://portal.example"
    })
@ActiveProfiles("test")
class LegacyCaseTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String RENDER = "/api/v1/integrations/pdf-render";
  private static final String MAIL = "/api/v1/integrations/mail-send";
  private static final String MOVE = "/api/internal/documents/move-pending";
  private static final String STORE = "/api/internal/documents/server-upload";

  private static final String UPLOAD =
      """
      {"pendingKey": "pending/bart/u1/a.pdf", "filename": "a.pdf",
       "contentType": "application/pdf"}""";

  /** A token per case, made on the first call and kept. */
  private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

  private static final List<String> CALLS = new CopyOnWriteArrayList<>();
  private static final List<JsonNode> MAILS = new CopyOnWriteArrayList<>();
  private static final List<String> RENDERED = new CopyOnWriteArrayList<>();
  private static final AtomicInteger FAILURES = new AtomicInteger();
  private static volatile String failing = "";
  private static final HttpServer SERVER = start();

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;

  @DynamicPropertySource
  static void outbound(DynamicPropertyRegistry registry) {
    String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
    registry.add("PATCHBAY_URL", () -> base);
    registry.add("BACKEND_URL", () -> base);
    registry.add("REGISTRY_URL", () -> base);
  }

  @AfterAll
  static void stop() {
    SERVER.stop(0);
  }

  @BeforeEach
  void reset() throws IOException {
    for (String service : List.of("vehicle", "business")) {
      String xml;
      try (InputStream in =
          new ClassPathResource("legacy-cases/" + service + "-registration.bpmn")
              .getInputStream()) {
        xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      }
      engine
          .getRepositoryService()
          .createDeployment()
          .name("legacy-" + service)
          .addString("legacy-" + service + ".bpmn", xml)
          .addClasspathResource(
              "processes/" + service + "-registration/" + service + "-auto-approval.dmn")
          .deploy();
    }
    MAILS.clear();
    TOKENS.clear();
    CALLS.clear();
    RENDERED.clear();
  }

  /** Other tests share the database and start the newest version. */
  @AfterEach
  void removeTheLegacyVersions() {
    engine
        .getRepositoryService()
        .createDeploymentQuery()
        .deploymentNameLike("legacy-%")
        .list()
        .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true));
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, " + RENDER,
    "businessRegistration, " + RENDER,
    "vehicleRegistration, " + STORE,
    "businessRegistration, " + STORE
  })
  void aRetryAfterAFailureStoresACertificateWithTheFirstToken(String process, String failingPath) {
    failing = failingPath;
    FAILURES.set(1);
    String id = caseAtIssuing(process);

    assertThatThrownBy(() -> runNextJob(id));
    String first = TOKENS.get(id);
    assertThat(first).isNotNull();
    assertThat(engine.getRuntimeService().getVariables(id)).doesNotContainKey("certificateNumber");

    runNextJob(id);

    assertThat(TOKENS).containsExactly(Map.entry(id, first));
    assertThat(CALLS.stream().filter("/rpc/issue_certificate"::equals)).hasSize(2);
    assertThat(QrSvg.decode(RENDERED.getLast()))
        .isEqualTo("https://portal.example/verify/" + first);
    assertThat(CALLS.getLast()).isEqualTo(STORE);
    assertThat(engine.getRuntimeService().getVariables(id))
        .containsKey("certificateNumber")
        .doesNotContainKey("certificateToken");
    assertThat(nextJob(id)).as("the case waits to record its outcome").isNotNull();
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, Task_GeneratePdf, approvalPdfAttachmentId",
    "businessRegistration, Task_GenerateFeeInvoicePdf, feeInvoicePdfAttachmentId"
  })
  void theInvoiceIsStillRenderedStoredAndAttached(String process, String task, String attachment) {
    FAILURES.set(0);
    String id = caseAt(process, task);

    runNextJob(id);

    assertThat(CALLS).filteredOn(c -> !c.startsWith("/rpc/")).containsExactly(RENDER, STORE, MAIL);
    assertThat(MAILS.getLast().path("attachments").get(0).path("base64").asString())
        .isEqualTo("JVBERi0xLjQK");
    assertThat(engine.getRuntimeService().getVariables(id)).containsEntry(attachment, "att-1");
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, Task_AttachIdDocument, idDocumentAttachmentId",
    "businessRegistration, Task_AttachAoaDocument, aoaDocumentAttachmentId"
  })
  void anUploadIsStillMovedThroughTheBackend(String process, String task, String attachment) {
    FAILURES.set(0);
    String id = caseAt(process, task);

    runNextJob(id);

    assertThat(CALLS).contains(MOVE);
    assertThat(engine.getRuntimeService().getVariables(id)).containsEntry(attachment, "att-1");
  }

  @Test
  void twoCasesGetDifferentTokens() {
    FAILURES.set(0);
    runNextJob(caseAtIssuing("vehicleRegistration"));
    runNextJob(caseAtIssuing("vehicleRegistration"));

    assertThat(RENDERED.stream().map(QrSvg::decode).distinct()).hasSize(2);
  }

  @ParameterizedTest
  @CsvSource({
    "vehicleRegistration, certificatePdfAttachmentId, /rpc/update_vehicle_applications",
    "businessRegistration, bcardPdfAttachmentId, /rpc/update_business_applications"
  })
  void aFailingCertificateEmailLeavesTheCertificateAndTheOutcome(
      String process, String attachment, String recordOutcome) {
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
    assertThat(engine.getRuntimeService().createIncidentQuery().processInstanceId(id).list())
        .singleElement()
        .satisfies(
            incident -> {
              assertThat(incident.getIncidentType()).isEqualTo("failedJob");
              assertThat(incident.getActivityId()).isEqualTo("Task_SendCertificateEmail");
            });
    assertThat(CALLS.stream().filter(MAIL::equals)).hasSize(attempts);
    assertThat(CALLS.stream().filter(STORE::equals)).hasSize(1);
    assertThat(CALLS.stream().filter(recordOutcome::equals)).hasSize(1);
    assertThat(engine.getRuntimeService().getVariables(id)).containsEntry(attachment, "att-1");

    FAILURES.set(0);
    runNextJob(id);

    assertThat(
            engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(id).count())
        .as("the case ends once the mail goes out")
        .isZero();
    assertThat(CALLS.stream().filter(STORE::equals)).hasSize(1);
  }

  private String caseAtIssuing(String process) {
    return caseAt(process, "Task_IssueCertificate");
  }

  private String caseAt(String process, String activity) {
    return engine
        .getRuntimeService()
        .createProcessInstanceByKey(process)
        .startBeforeActivity(activity)
        .setVariables(
            Variables.createVariables()
                .putValue("initiator", "bart")
                .putValue("vehicleMake", "Škoda")
                .putValue("vehicleModel", "Octavia")
                .putValue("objectId", "TMBJC23456789012X")
                .putValue("price", 3000.0)
                .putValue("stateFee", 25.0)
                .putValue("applicantAdult", true)
                .putValue("shareCapital", 2500)
                .putValue("applicantResidency", "citizen")
                .putValue("pendingIdDocument", SpinValues.jsonValue(UPLOAD).create())
                .putValue("pendingAoaDocument", SpinValues.jsonValue(UPLOAD).create())
                .putValue("additionalOwners", SpinValues.jsonValue("[]").create())
                .putValue("additionalFounders", SpinValues.jsonValue("[]").create())
                .putValue("applicantHasEmail", true))
        .execute()
        .getId();
  }

  private void runNextJob(String id) {
    engine.getManagementService().executeJob(nextJob(id).getId());
  }

  private Job nextJob(String id) {
    return engine.getManagementService().createJobQuery().processInstanceId(id).singleResult();
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", LegacyCaseTest::answer);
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
    if (path.equals(RENDER)) {
      RENDERED.add(request.path("html").asString());
    }
    if (path.equals(MAIL)) {
      MAILS.add(request);
    }
    int status = 200;
    String body;
    if (path.equals(failing) && FAILURES.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
      status = 500;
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
            case RENDER -> "{\"filename\": \"c.pdf\", \"base64\": \"JVBERi0xLjQK\"}";
            case STORE, MOVE -> "{\"attachmentId\": \"att-1\"}";
            default -> "{\"caseId\": \"stub\", \"companyName\": \"Näidis OÜ\"}";
          };
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
