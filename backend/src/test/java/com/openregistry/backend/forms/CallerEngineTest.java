package com.openregistry.backend.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.backend.security.BackofficeAccessFilter;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** The engine calls made with the caller's own Bearer. */
class CallerEngineTest {

  private HttpServer server;
  private final List<String> queries = new CopyOnWriteArrayList<>();
  private final List<String> bearers = new CopyOnWriteArrayList<>();
  private final List<String> ingress = new CopyOnWriteArrayList<>();
  private volatile String count = "{\"count\":1}";

  @BeforeEach
  void setUp() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/engine-rest/task/count",
        ex -> {
          queries.add(ex.getRequestURI().getQuery());
          bearers.add(ex.getRequestHeaders().getFirst("Authorization"));
          ingress.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Backoffice-Ingress")));
          byte[] body = count.getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "application/json");
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.createContext(
        "/engine-rest/task",
        ex -> {
          String query = ex.getRequestURI().getQuery();
          queries.add(query);
          bearers.add(ex.getRequestHeaders().getFirst("Authorization"));
          byte[] body =
              (query.startsWith("assignee=")
                      ? "[{\"id\":\"t-1\"}]"
                      : "[{\"id\":\"t-1\"},{\"id\":\"t-2\"}]")
                  .getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "application/json");
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.createContext(
        "/engine-rest/task/task-1/complete",
        ex -> {
          byte[] body =
              "{\"type\":\"VariablePolicyViolation\",\"message\":\"variable 'x' is not writable\"}"
                  .getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "application/json");
          ex.sendResponseHeaders(403, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.start();
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  private CallerEngine engine() {
    return new CallerEngine(
        "http://127.0.0.1:" + server.getAddress().getPort(), "test-ingress-token");
  }

  @Test
  void aCandidateIsAskedForWithAssignedTasksIncludedAndTheCallersBearer() {
    assertThat(engine().isCandidate("caller-token", "task-1", "homer")).isTrue();

    assertThat(queries)
        .containsExactly("taskId=task-1&candidateUser=homer&includeAssignedTasks=true");
    assertThat(bearers).containsExactly("Bearer caller-token");
    assertThat(ingress).containsExactly("null");
  }

  @Test
  void theBackofficeProofGoesOnlyWithARequestThatBroughtIt() {
    MockHttpServletRequest proven = new MockHttpServletRequest();
    proven.setAttribute(BackofficeAccessFilter.THROUGH_BACKOFFICE, Boolean.TRUE);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(proven));
    try {
      engine().isCandidate("caller-token", "task-1", "homer");
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }
    RequestContextHolder.setRequestAttributes(
        new ServletRequestAttributes(new MockHttpServletRequest()));
    try {
      engine().isCandidate("caller-token", "task-1", "homer");
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }

    assertThat(ingress).containsExactly("test-ingress-token", "null");
  }

  @Test
  void workableTasksAreTheAssignedAndTheOfferedOnesOnceEach() {
    assertThat(engine().workableTasks("caller-token", "homer"))
        .extracting(task -> task.path("id").asString())
        .containsExactly("t-1", "t-2");

    assertThat(queries)
        .containsExactly(
            "assignee=homer&sortBy=created&sortOrder=desc",
            "candidateUser=homer&unassigned=true&sortBy=created&sortOrder=desc");
    assertThat(bearers).containsOnly("Bearer caller-token");
  }

  @Test
  void aCountOfZeroIsNotACandidate() {
    count = "{\"count\":0}";

    assertThat(engine().isCandidate("caller-token", "task-1", "homer")).isFalse();
  }

  @Test
  void anEngineRefusalKeepsItsStatusTypeAndMessage() {
    assertThatThrownBy(
            () ->
                engine()
                    .complete(
                        "caller-token",
                        "task-1",
                        new tools.jackson.databind.ObjectMapper().createObjectNode()))
        .isInstanceOfSatisfying(
            CallerEngine.EngineException.class,
            e -> {
              assertThat(e.status()).isEqualTo(403);
              assertThat(e.type()).isEqualTo("VariablePolicyViolation");
              assertThat(e.getMessage()).isEqualTo("variable 'x' is not writable");
            });
  }
}
