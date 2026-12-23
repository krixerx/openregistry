package com.openregistry.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.documents.QrSvg;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Blob;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.runtime.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/**
 * A certificate's token mapped through {@code pdf.transientName} reaches the document rendered in
 * the same transaction unchanged, and no table of the engine's database ever holds it.
 */
@SpringBootTest(
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "BACKEND_URL=http://localhost:8085",
      "PATCHBAY_URL=http://localhost:8090",
      "FRONTEND_BASE_URL=https://portal.example"
    })
@ActiveProfiles("test")
class TransientTokenDocumentTest {

  private static final String TOKEN = "Zk3-uQ_9bXv0LmT7rYpAeg";
  private static final Map<String, String> RECEIVED = new ConcurrentHashMap<>();
  private static HttpServer server;

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;
  @Autowired private JdbcTemplate jdbc;

  @BeforeAll
  static void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          RECEIVED.put(
              path, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] answer =
              ("/issue".equals(path)
                      ? "{\"token\":\""
                          + TOKEN
                          + "\",\"number\":\"EE12345678\",\"issuedOn\":\"2026-12-23\"}"
                      : "{}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    server.start();
  }

  @AfterAll
  static void stopServer() {
    server.stop(0);
  }

  @Test
  void aDocumentReadsTheTransientTokenAndNoTableKeepsIt() {
    engine
        .getRepositoryService()
        .createDeployment()
        .name("transient-token-test")
        .addClasspathResource("transient-token/transient-token-test.bpmn")
        .addClasspathResource("transient-token/render.json.ftl")
        .deploy();
    String id =
        engine
            .getRuntimeService()
            .startProcessInstanceByKey(
                "transientToken",
                Map.of("stubUrl", "http://127.0.0.1:" + server.getAddress().getPort()))
            .getId();
    Job job = engine.getManagementService().createJobQuery().processInstanceId(id).singleResult();
    engine.getManagementService().executeJob(job.getId());

    String html = new ObjectMapper().readTree(RECEIVED.get("/render")).path("html").asString();
    assertThat(QrSvg.decode(html)).isEqualTo("https://portal.example/verify/" + TOKEN);
    assertThat(engine.getTaskService().createTaskQuery().processInstanceId(id).count())
        .as("the transaction committed")
        .isEqualTo(1);

    assertThat(columnsHolding("EE12345678"))
        .as("the scan finds a variable that is stored")
        .contains("ACT_RU_VARIABLE.TEXT_", "ACT_HI_VARINST.TEXT_");
    assertThat(columnsHolding(TOKEN)).isEmpty();
  }

  /** Every column of every table with a value that contains the text, as text or as bytes. */
  private List<String> columnsHolding(String text) {
    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'PUBLIC'",
            String.class);
    assertThat(tables).contains("ACT_RU_VARIABLE", "ACT_HI_VARINST", "ACT_GE_BYTEARRAY");
    List<String> holding = new ArrayList<>();
    for (String table : tables) {
      jdbc.query(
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
}
