package com.openregistry.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.engine.EngineClient;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** The change stream over real HTTP, through Tomcat and the real security chains. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "app.notifications.stream.heartbeat=1s",
      "app.notifications.stream.max-age=5s",
      "app.notifications.stream.max-per-user=2",
      "app.notifications.stream.max-total=3"
    })
class ChangeStreamHttpTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @LocalServerPort int port;
  @Autowired ChangeStreams streams;
  @Autowired CaseHistoryIngest ingest;
  @Autowired ObjectMapper json;
  @MockitoBean JwtDecoder tokens;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final HttpClient http = HttpClient.newHttpClient();
  private final String run = UUID.randomUUID().toString();
  private final String bart = "bart-" + run;
  private final String lisa = "lisa-" + run;

  @BeforeEach
  void everyTokenIsItsUsersName() {
    when(tokens.decode(anyString()))
        .thenAnswer(
            call -> {
              String token = call.getArgument(0);
              if (token.equals("forged")) {
                throw new BadJwtException("forged");
              }
              Instant now = Instant.now();
              return Jwt.withTokenValue(token)
                  .header("alg", "none")
                  .subject(UUID.randomUUID().toString())
                  .issuedAt(now)
                  .expiresAt(now.plusSeconds(300))
                  .claim("azp", "openregistry-frontend")
                  .claim("realm_access", Map.of("roles", List.of("civil-servant")))
                  .claim(token.equals("nameless") ? "client_id" : "preferred_username", token)
                  .build();
            });
  }

  @AfterEach
  void endClients() throws Exception {
    http.shutdownNow();
    await(() -> streams.openCount() == 0, Duration.ofSeconds(10));
  }

  @Test
  void aCaseChangeReachesOnlyItsApplicant() throws Exception {
    Client mine = connect(bart);
    Client other = connect(lisa);

    String pi = "pi-" + UUID.randomUUID();
    new CaseFixtures(ingest, json).start(pi, "svc", bart, T0).apply();

    assertThat(mine.next("data:")).isEqualTo("data: " + pi);
    assertThat(other.next(":keep")).isNotNull();
    assertThat(other.seen).noneMatch(line -> line.contains(pi));
  }

  @Test
  void theResponseIsNeitherStoredNorBuffered() throws Exception {
    Client client = connect(bart);
    assertThat(client.response.headers().firstValue("Content-Type").orElseThrow())
        .startsWith("text/event-stream");
    assertThat(client.response.headers().firstValue("Cache-Control")).contains("no-store");
    assertThat(client.response.headers().firstValue("X-Accel-Buffering")).contains("no");
  }

  @Test
  void withoutAValidTokenItIsRefused() throws Exception {
    assertThat(refusal(null).statusCode()).isEqualTo(401);
    HttpResponse<String> forged = refusal("forged");
    assertThat(forged.statusCode()).isEqualTo(401);
    assertThat(forged.body()).contains("\"unauthorized\"");
    HttpResponse<String> nameless = refusal("nameless");
    assertThat(nameless.statusCode()).isEqualTo(403);
    assertThat(nameless.body()).contains("\"forbidden\"");
    assertThat(streams.openCount()).isZero();
  }

  @Test
  void aUsersNewStreamReplacesTheirOldestAndAFullServerRefuses() throws Exception {
    Client first = connect(bart);
    Client second = connect(bart);
    Client third = connect(bart);
    assertThat(first.ended.await(3)).isTrue();
    assertThat(second.next(":keep")).isNotNull();
    assertThat(third.next(":keep")).isNotNull();

    connect(lisa);
    HttpResponse<String> full = refusal("homer-" + run);
    assertThat(full.statusCode()).isEqualTo(503);
    assertThat(full.body()).contains("\"too_many_streams\"");
  }

  @Test
  void endingAStreamFromEitherSideLogsNoFailure(CapturedOutput output) throws Exception {
    Client left = connect(bart);
    left.close();
    await(() -> streams.openCount() == 0, Duration.ofSeconds(5));

    Client aged = connect(bart);
    assertThat(aged.ended.await(8)).isTrue();
    assertThat(streams.openCount()).isZero();

    Thread.sleep(500);
    assertThat(output.getAll())
        .doesNotContain("Request GET /api/notifications/stream failed")
        .doesNotContain("Refused GET /api/notifications/stream")
        .doesNotContain("AccessDenied")
        .doesNotContain("AuthorizationDenied")
        .doesNotContain("Exception:")
        .doesNotContain("\tat ");
  }

  private HttpRequest request(String token) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/notifications/stream"))
            .header("Accept", "text/event-stream");
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return request.build();
  }

  private HttpResponse<String> refusal(String token) throws Exception {
    return http.send(request(token), HttpResponse.BodyHandlers.ofString());
  }

  private Client connect(String user) throws Exception {
    Client client = new Client(http.send(request(user), HttpResponse.BodyHandlers.ofInputStream()));
    assertThat(client.response.statusCode()).isEqualTo(200);
    assertThat(client.next(":open")).isNotNull();
    return client;
  }

  private interface Condition {
    boolean met();
  }

  private static void await(Condition condition, Duration limit) throws InterruptedException {
    Instant end = Instant.now().plus(limit);
    while (!condition.met()) {
      assertThat(Instant.now()).as("waited too long").isBefore(end);
      Thread.sleep(50);
    }
  }

  private static final class Ended {
    private final java.util.concurrent.CountDownLatch latch =
        new java.util.concurrent.CountDownLatch(1);

    boolean await(int seconds) throws InterruptedException {
      return latch.await(seconds, TimeUnit.SECONDS);
    }
  }

  /** One open stream, its lines read on a thread of its own. */
  private static final class Client {
    final HttpResponse<InputStream> response;
    final List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
    final Ended ended = new Ended();
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();

    Client(HttpResponse<InputStream> response) {
      this.response = response;
      Thread.ofVirtual().start(this::read);
    }

    private void read() {
      try (BufferedReader in =
          new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
        in.lines()
            .forEach(
                line -> {
                  seen.add(line);
                  lines.add(line);
                });
      } catch (IOException | UncheckedIOException e) {
        // The test closed the stream.
      } finally {
        ended.latch.countDown();
      }
    }

    String next(String prefix) throws InterruptedException {
      for (String line; (line = lines.poll(5, TimeUnit.SECONDS)) != null; ) {
        if (line.startsWith(prefix)) {
          return line;
        }
      }
      return null;
    }

    void close() throws IOException {
      response.body().close();
    }
  }
}
