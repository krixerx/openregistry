package com.openregistry.backend.persons;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** An in-process Patchbay that answers each integration path with a canned status and body. */
final class StubPatchbay implements AutoCloseable {

  record Call(String path, String apiKey, String body) {}

  record Answer(int status, String body, String location) {}

  static final String BART =
      "{\"id\":\"e698078e-6cd0-4ae0-804a-19138936165a\",\"personalCode\":\"39001010001\","
          + "\"givenName\":\"Bart\",\"familyName\":\"Simpson\",\"contacts\":["
          + "{\"kind\":\"email\",\"value\":\"bart@example.com\",\"relation\":\"self\","
          + "\"name\":null,\"primary\":true},"
          + "{\"kind\":\"mobile\",\"value\":\"+372 5555 0001\",\"relation\":\"self\","
          + "\"name\":null,\"primary\":true}]}";

  static final String NOT_FOUND =
      "{\"code\":\"PT404\",\"details\":null,\"hint\":null,\"message\":\"person_not_found\"}";

  static final String EXISTS =
      "{\"code\":\"PT409\",\"details\":null,\"hint\":null,\"message\":\"person_exists\"}";

  /** Patchbay's own answer for an integration it does not have. */
  static final String SPRING_404 =
      "{\"timestamp\":\"2026-12-18T15:16:24.551Z\",\"status\":404,\"error\":\"Not Found\","
          + "\"path\":\"/api/v1/integrations/person-find\"}";

  private final HttpServer server;
  private final Map<String, Answer> answers = new ConcurrentHashMap<>();
  final List<Call> calls = new CopyOnWriteArrayList<>();

  StubPatchbay() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String path = exchange.getRequestURI().getRawPath();
          calls.add(new Call(path, exchange.getRequestHeaders().getFirst("X-API-Key"), body));
          Answer answer = answers.getOrDefault(path, new Answer(404, SPRING_404, null));
          byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          if (answer.location() != null) {
            exchange.getResponseHeaders().set("Location", answer.location());
          }
          exchange.sendResponseHeaders(answer.status(), bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  void answer(String integration, int status, String body) {
    answers.put("/api/v1/integrations/" + integration, new Answer(status, body, null));
  }

  void redirect(String integration, String location) {
    answers.put("/api/v1/integrations/" + integration, new Answer(302, "", location));
  }

  void reset() {
    answers.clear();
    calls.clear();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
