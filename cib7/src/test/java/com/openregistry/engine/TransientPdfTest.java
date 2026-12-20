package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.runtime.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A PDF mapped through {@code pdf.transientBytes} reaches the later connectors and payload
 * templates of its transaction and is never written to the runtime or history variable tables.
 */
@SpringBootTest(
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "BACKEND_URL=http://localhost:8085",
      "PATCHBAY_URL=http://localhost:8090"
    })
@ActiveProfiles("test")
class TransientPdfTest {

  private static final byte[] PDF =
      "%PDF-1.7 transient test document".getBytes(StandardCharsets.UTF_8);
  private static final String BASE64 = Base64.getEncoder().encodeToString(PDF);
  private static final Map<String, String> RECEIVED = new ConcurrentHashMap<>();
  private static HttpServer server;

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;

  @BeforeAll
  static void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          try (InputStream body = exchange.getRequestBody()) {
            RECEIVED.put(path, new String(body.readAllBytes(), StandardCharsets.UTF_8));
          }
          String answer =
              switch (path) {
                case "/generate" -> "{\"base64\":\"" + BASE64 + "\",\"filename\":\"t.pdf\"}";
                case "/store" -> "{\"attachmentId\":\"att-1\"}";
                default -> "{}";
              };
          byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterAll
  static void stopServer() {
    server.stop(0);
  }

  @Test
  void transientPdfReachesLaterTasksOfItsTransactionAndIsNeverStored() {
    engine
        .getRepositoryService()
        .createDeployment()
        .name("transient-pdf-test")
        .addClasspathResource("transient-pdf/transient-pdf-test.bpmn")
        .addClasspathResource("transient-pdf/send.json.ftl")
        .deploy();
    String stubUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    String id =
        engine
            .getRuntimeService()
            .startProcessInstanceByKey("transientPdf", Map.of("stubUrl", stubUrl))
            .getId();
    Job job = engine.getManagementService().createJobQuery().processInstanceId(id).singleResult();
    engine.getManagementService().executeJob(job.getId());

    assertTrue(RECEIVED.get("/store").contains(BASE64), RECEIVED.get("/store"));
    assertTrue(RECEIVED.get("/mail").contains(BASE64), RECEIVED.get("/mail"));
    assertEquals(
        1, engine.getTaskService().createTaskQuery().processInstanceId(id).count(), "not parked");

    assertEquals(
        0,
        engine
            .getRuntimeService()
            .createVariableInstanceQuery()
            .processInstanceIdIn(id)
            .variableName("pdfBytes")
            .count());
    assertEquals(
        0,
        engine
            .getHistoryService()
            .createHistoricVariableInstanceQuery()
            .processInstanceId(id)
            .variableName("pdfBytes")
            .count());
    assertEquals(
        0,
        engine.getHistoryService().createHistoricDetailQuery().processInstanceId(id).list().stream()
            .filter(
                d ->
                    d instanceof org.cibseven.bpm.engine.history.HistoricVariableUpdate u
                        && "pdfBytes".equals(u.getVariableName()))
            .count());
    assertEquals(
        "att-1",
        engine.getRuntimeService().getVariable(id, "pdfAttachmentId"),
        "the non-transient output was kept");
  }
}
