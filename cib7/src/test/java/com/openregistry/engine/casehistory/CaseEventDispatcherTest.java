package com.openregistry.engine.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openregistry.engine.OutboundCredentialsInterceptor;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Delivery of the outbox to a stub backend: order, retries, gaps, parking and the token. */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CaseEventDispatcherTest {

  private static final String TOKEN = "dispatcher-test-token";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private CaseEventOutbox caseEventOutbox;
  @Autowired private DataSource dataSource;
  @Autowired private PlatformTransactionManager platformTransactionManager;

  private HttpServer backend;
  private HttpServer elsewhere;
  private final List<Received> received = new CopyOnWriteArrayList<>();
  private final List<Received> receivedElsewhere = new CopyOnWriteArrayList<>();
  private final Map<String, Deque<Reply>> replies = new ConcurrentHashMap<>();
  private final MutableClock clock = new MutableClock();
  private TransactionTemplate transactionTemplate;
  private CaseEventDispatcher caseEventDispatcher;

  record Received(String path, String token, String apiKey, JsonNode body) {
    String caseId() {
      return body.path("processInstanceId").asString();
    }

    List<Long> seqs() {
      return body.path("events").valueStream().map(e -> e.path("seq").asLong()).toList();
    }
  }

  record Reply(int status, String body, String location) {
    static Reply ok(long lastSeq) {
      return new Reply(200, "{\"accepted\":1,\"lastSeq\":" + lastSeq + "}", null);
    }

    static Reply gap(long expected) {
      return new Reply(
          409,
          "{\"code\":\"sequence_gap\",\"message\":\"gap\",\"expectedSeq\":" + expected + "}",
          null);
    }
  }

  @BeforeEach
  void setUp() throws IOException {
    new JdbcTemplate(dataSource).update("delete from or_case_event_outbox");
    new JdbcTemplate(dataSource).update("delete from or_case_event_seq");
    backend = server(received, true);
    elsewhere = server(receivedElsewhere, false);
    String base = "http://127.0.0.1:" + backend.getAddress().getPort();
    OutboundCredentialsInterceptor outboundCredentialsInterceptor =
        new OutboundCredentialsInterceptor(
            base, base, base, base, "patchbay-key", TOKEN, "registry-token", "documents-token");
    transactionTemplate = new TransactionTemplate(platformTransactionManager);
    caseEventDispatcher =
        new CaseEventDispatcher(
            caseEventOutbox,
            new CaseEventClient(base, outboundCredentialsInterceptor),
            transactionTemplate,
            false,
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            Duration.ofMinutes(1),
            100,
            clock);
  }

  @AfterEach
  void tearDown() {
    backend.stop(0);
    elsewhere.stop(0);
  }

  private HttpServer server(List<Received> log, boolean scripted) throws IOException {
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
          Received request =
              new Received(
                  exchange.getRequestURI().getPath(),
                  exchange.getRequestHeaders().getFirst("X-Internal-Token"),
                  exchange.getRequestHeaders().getFirst("X-API-Key"),
                  body);
          log.add(request);
          Reply reply = Reply.ok(0);
          if (scripted) {
            Deque<Reply> queue = replies.get(request.caseId());
            if (queue != null && !queue.isEmpty()) {
              reply = queue.size() > 1 ? queue.poll() : queue.peek();
            } else {
              List<Long> seqs = request.seqs();
              reply = Reply.ok(seqs.isEmpty() ? 0 : seqs.getLast());
            }
          }
          answer(exchange, reply);
        });
    server.start();
    return server;
  }

  private static void answer(HttpExchange exchange, Reply reply) throws IOException {
    if (reply.location() != null) {
      exchange.getResponseHeaders().set("Location", reply.location());
    }
    byte[] bytes =
        reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) {
      try (OutputStream out = exchange.getResponseBody()) {
        out.write(bytes);
      }
    }
    exchange.close();
  }

  private void script(String caseId, Reply... answers) {
    replies.put(caseId, new ArrayDeque<>(List.of(answers)));
  }

  private void events(String caseId, int n) {
    transactionTemplate.executeWithoutResult(
        status -> {
          caseEventOutbox.start(caseId, Instant.now(), facts("case-started"));
          for (int i = 2; i <= n; i++) {
            caseEventOutbox.append(caseId, Instant.now(), facts("data-changed"));
          }
        });
  }

  private static ObjectNode facts(String type) {
    return JSON.createObjectNode().put("type", type);
  }

  private List<Long> pending(String caseId) {
    return new JdbcTemplate(dataSource)
        .queryForList(
            "select seq from or_case_event_outbox where process_instance_id = ? order by seq",
            Long.class,
            caseId);
  }

  private List<Received> sentFor(String caseId) {
    return received.stream().filter(r -> r.caseId().equals(caseId)).toList();
  }

  @Test
  void eventsArriveInOrderWithTheTokenAndAreDeletedOnceConfirmed() {
    events("case-a", 3);

    caseEventDispatcher.round();

    assertThat(sentFor("case-a")).hasSize(1);
    Received batch = sentFor("case-a").getFirst();
    assertThat(batch.path()).isEqualTo("/api/internal/case-history/events");
    assertThat(batch.seqs()).containsExactly(1L, 2L, 3L);
    assertThat(batch.token()).isEqualTo(TOKEN);
    assertThat(batch.apiKey()).isNull();
    assertThat(batch.body().path("events").get(0).path("type").asString())
        .isEqualTo("case-started");
    assertThat(pending("case-a")).isEmpty();
  }

  @Test
  void aServerErrorKeepsTheEventsAndRetriesAfterTheBackOff() {
    events("case-a", 2);
    script("case-a", new Reply(503, "{}", null), Reply.ok(2));

    caseEventDispatcher.round();
    assertThat(pending("case-a")).containsExactly(1L, 2L);

    caseEventDispatcher.round();
    assertThat(sentFor("case-a")).hasSize(1);

    clock.advance(Duration.ofSeconds(2));
    caseEventDispatcher.round();
    assertThat(sentFor("case-a")).hasSize(2);
    assertThat(sentFor("case-a").getLast().seqs()).containsExactly(1L, 2L);
    assertThat(pending("case-a")).isEmpty();
  }

  @Test
  void aGapAnswerResendsFromTheExpectedSequence() {
    events("case-a", 3);
    script("case-a", Reply.gap(3), Reply.ok(3));

    caseEventDispatcher.round();
    assertThat(pending("case-a")).containsExactly(3L);
    caseEventDispatcher.round();

    assertThat(sentFor("case-a"))
        .extracting(Received::seqs)
        .containsExactly(List.of(1L, 2L, 3L), List.of(3L));
    assertThat(pending("case-a")).isEmpty();
  }

  @Test
  void aGapForEventsNoLongerHeldParksOnlyThatCaseAndLogsAnError() {
    events("case-a", 4);
    caseEventOutbox.deleteUpTo("case-a", 2);
    events("case-b", 1);
    script("case-a", Reply.gap(1));
    Logger logger = (Logger) LoggerFactory.getLogger(CaseEventDispatcher.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    logger.addAppender(logs);
    try {
      caseEventDispatcher.round();
    } finally {
      logger.detachAppender(logs);
    }

    assertThat(caseEventDispatcher.isParked("case-a")).isTrue();
    assertThat(pending("case-a")).containsExactly(3L, 4L);
    assertThat(logs.list)
        .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("case-a"));
    assertThat(pending("case-b")).isEmpty();

    clock.advance(Duration.ofMinutes(5));
    caseEventDispatcher.round();
    assertThat(sentFor("case-a")).hasSize(1);
  }

  @Test
  void aFailingCaseDoesNotBlockAnother() {
    events("case-a", 2);
    events("case-b", 2);
    script("case-a", new Reply(500, "{}", null));

    caseEventDispatcher.round();

    assertThat(pending("case-a")).containsExactly(1L, 2L);
    assertThat(sentFor("case-b")).hasSize(1);
    assertThat(pending("case-b")).isEmpty();
  }

  @Test
  void aRedirectIsNotFollowedSoTheTokenGoesNowhereElse() {
    events("case-a", 1);
    String target = "http://127.0.0.1:" + elsewhere.getAddress().getPort() + "/collect";
    script("case-a", new Reply(307, null, target));

    caseEventDispatcher.round();

    assertThat(sentFor("case-a")).hasSize(1);
    assertThat(receivedElsewhere).isEmpty();
    assertThat(pending("case-a")).containsExactly(1L);
  }

  @Test
  void theTokenGoesOnlyToTheBackendsInternalPath() throws Exception {
    String base = "http://127.0.0.1:" + backend.getAddress().getPort();
    OutboundCredentialsInterceptor outboundCredentialsInterceptor =
        new OutboundCredentialsInterceptor(
            "http://patchbay:8080",
            base,
            "http://registry:3000",
            "http://documents:8086",
            "patchbay-key",
            TOKEN,
            "registry-token",
            "documents-token");

    assertThat(
            outboundCredentialsInterceptor.credentialFor(
                java.net.URI.create(base + CaseEventClient.PATH)))
        .contains(Map.entry("X-Internal-Token", TOKEN));
    assertThat(
            outboundCredentialsInterceptor.credentialFor(
                java.net.URI.create(base + "/api/public/services")))
        .isEmpty();
    assertThat(
            outboundCredentialsInterceptor.credentialFor(
                java.net.URI.create(
                    "http://127.0.0.1:" + elsewhere.getAddress().getPort() + CaseEventClient.PATH)))
        .isEmpty();
  }

  @Test
  void aClientPointedElsewhereSendsNoToken() {
    String base = "http://127.0.0.1:" + backend.getAddress().getPort();
    String other = "http://127.0.0.1:" + elsewhere.getAddress().getPort();
    events("case-a", 1);
    CaseEventClient caseEventClient =
        new CaseEventClient(
            other,
            new OutboundCredentialsInterceptor(
                base,
                base,
                base,
                base,
                "patchbay-key",
                TOKEN,
                "registry-token",
                "documents-token"));

    caseEventClient.post("case-a", caseEventOutbox.claim("case-a", 10));

    assertThat(receivedElsewhere).hasSize(1);
    assertThat(receivedElsewhere.getFirst().token()).isNull();
    assertThat(receivedElsewhere.getFirst().apiKey()).isNull();
  }

  @Test
  void aNudgeDeliversWithoutWaitingForTheInterval() throws InterruptedException {
    String base = "http://127.0.0.1:" + backend.getAddress().getPort();
    CaseEventDispatcher caseEventDispatcher =
        new CaseEventDispatcher(
            caseEventOutbox,
            new CaseEventClient(
                base,
                new OutboundCredentialsInterceptor(
                    base,
                    base,
                    base,
                    base,
                    "patchbay-key",
                    TOKEN,
                    "registry-token",
                    "documents-token")),
            transactionTemplate,
            true,
            Duration.ofHours(1),
            Duration.ofSeconds(1),
            Duration.ofMinutes(1),
            100,
            clock);
    events("case-a", 2);
    caseEventDispatcher.start();
    try {
      caseEventDispatcher.nudge();
      for (int i = 0; i < 100 && !pending("case-a").isEmpty(); i++) {
        Thread.sleep(50);
      }
    } finally {
      caseEventDispatcher.stop();
    }

    assertThat(sentFor("case-a")).hasSize(1);
    assertThat(pending("case-a")).isEmpty();
  }

  @Test
  void aBatchStopsAtAHoleInTheSequence() {
    List<CaseEventOutbox.Row> rows =
        List.of(
            new CaseEventOutbox.Row(1, 1, "{}"),
            new CaseEventOutbox.Row(2, 2, "{}"),
            new CaseEventOutbox.Row(3, 4, "{}"));

    assertThat(CaseEventDispatcher.consecutive(rows))
        .extracting(CaseEventOutbox.Row::seq)
        .containsExactly(1L, 2L);
  }

  @Test
  void aTombstoneAnswerDeletesTheEvents() {
    events("case-a", 3);
    script("case-a", new Reply(200, "{\"accepted\":0,\"lastSeq\":3}", null));

    caseEventDispatcher.round();

    assertThat(pending("case-a")).isEmpty();
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
