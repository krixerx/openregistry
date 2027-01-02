package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.runtime.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A refused or failed connector call fails its job and becomes an incident, instead of passing as
 * done.
 */
@SpringBootTest(
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "BACKEND_URL=http://localhost:8085",
      "app.patchbay.api-key=refusal-test-key"
    })
@ActiveProfiles("test")
class OutboundRefusalTest {

  private static final AtomicInteger STATUS = new AtomicInteger(200);
  private static HttpServer patchbay;

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @BeforeAll
  static void startPatchbay() throws IOException {
    patchbay = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    patchbay.createContext(
        "/",
        exchange -> {
          try (InputStream body = exchange.getRequestBody()) {
            body.readAllBytes();
          }
          byte[] answer = "{\"code\":\"upstream_failed\"}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(STATUS.get(), answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    patchbay.start();
  }

  @AfterAll
  static void stopPatchbay() {
    patchbay.stop(0);
  }

  @DynamicPropertySource
  static void destinations(DynamicPropertyRegistry registry) {
    registry.add("PATCHBAY_URL", () -> "http://127.0.0.1:" + patchbay.getAddress().getPort());
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 404, 500, 502, 503})
  void aRefusedMailSendFailsTheJobAndKeepsTheProcessAtTheTask(int status) {
    STATUS.set(status);
    String id = start();
    Job job = job(id);

    RuntimeException failure =
        assertThrows(
            RuntimeException.class,
            () -> processEngine.getManagementService().executeJob(job.getId()));

    Job failed = job(id);
    assertNotNull(failed, "the job was consumed although the call failed");
    assertEquals(job.getRetries() - 1, failed.getRetries());
    String trace = processEngine.getManagementService().getJobExceptionStacktrace(failed.getId());
    assertTrue(trace.contains("mail-send answered " + status), causes(failure));
    assertFalse(trace.contains("to=someone"), trace);
    assertNull(
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(id)
            .finished()
            .singleResult(),
        "the process went on as if the mail was sent");
  }

  @Test
  void anAcceptedMailSendCompletesTheTask() {
    STATUS.set(202);
    String id = start();
    processEngine.getManagementService().executeJob(job(id).getId());

    assertNull(job(id));
    assertNotNull(
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(id)
            .finished()
            .singleResult());
  }

  @Test
  void aLookupThatAcceptsNotFoundReadsA404AsAnAnswer() {
    STATUS.set(404);
    String id = start("outboundLookup");
    processEngine.getManagementService().executeJob(job(id).getId());

    assertNull(job(id));
    assertEquals("no", processEngine.getRuntimeService().getVariable(id, "found"));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 500, 502})
  void aLookupThatAcceptsNotFoundStillFailsOnEveryOtherRefusal(int status) {
    STATUS.set(status);
    String id = start("outboundLookup");
    Job job = job(id);

    assertThrows(
        RuntimeException.class, () -> processEngine.getManagementService().executeJob(job.getId()));

    Job failed = job(id);
    assertNotNull(failed, "the job was consumed although the call failed");
    assertTrue(
        processEngine
            .getManagementService()
            .getJobExceptionStacktrace(failed.getId())
            .contains("person-read answered " + status));
    assertNull(processEngine.getRuntimeService().getVariable(id, "found"));
  }

  private String start() {
    return start("outboundRefusal");
  }

  private String start(String key) {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("outboundRefusal")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("outbound-refusal-test")
          .addClasspathResource("outbound-refusal/outbound-refusal-test.bpmn")
          .deploy();
    }
    return processEngine.getRuntimeService().startProcessInstanceByKey(key).getId();
  }

  private Job job(String processInstanceId) {
    return processEngine
        .getManagementService()
        .createJobQuery()
        .processInstanceId(processInstanceId)
        .singleResult();
  }

  private static String causes(Throwable failure) {
    StringBuilder messages = new StringBuilder();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      messages.append(t.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
