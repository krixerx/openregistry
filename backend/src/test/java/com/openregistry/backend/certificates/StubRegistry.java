package com.openregistry.backend.certificates;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** An in-process domain registry: one fixed answer per function, and every call it received. */
final class StubRegistry implements AutoCloseable {

  static final String NOT_FOUND = "{\"code\":\"PT404\",\"message\":\"not_found\"}";

  record Call(String function, String body) {}

  private record Answer(int status, String body) {}

  final List<Call> calls = new CopyOnWriteArrayList<>();
  private final Map<String, Answer> answers = new ConcurrentHashMap<>();
  private final HttpServer server;

  StubRegistry() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    server.createContext(
        "/rpc/",
        exchange -> {
          String function = exchange.getRequestURI().getPath().substring("/rpc/".length());
          String sent =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          calls.add(new Call(function, sent));
          Answer answer = answers.getOrDefault(function, new Answer(404, NOT_FOUND));
          byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(answer.status(), body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  void answer(String function, int status, String body) {
    answers.put(function, new Answer(status, body));
  }

  void reset() {
    calls.clear();
    answers.clear();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
