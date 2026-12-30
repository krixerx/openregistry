package com.openregistry.documents;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Answers as pdfgenrs would and keeps what it was sent. */
public final class RendererStub {

  public static final String PDF = "%PDF-1.7 test";

  public final List<String> paths = new CopyOnWriteArrayList<>();
  public final List<String> bodies = new CopyOnWriteArrayList<>();
  private final HttpServer server;
  private volatile int status;
  private volatile String answer;

  public RendererStub() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    server.createContext(
        "/",
        ex -> {
          paths.add(ex.getRequestURI().getRawPath());
          bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] body = answer.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(status, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.start();
    reset();
  }

  public void reset() {
    paths.clear();
    bodies.clear();
    answer(200, PDF);
  }

  public void answer(int status, String body) {
    this.status = status;
    this.answer = body;
  }

  public void register(DynamicPropertyRegistry properties) {
    properties.add("app.renderer-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
  }
}
