package com.openregistry.documents;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Answers as pdfgenrs would and keeps what it was sent. */
public final class RendererStub {

  public static final String PDF = "%PDF-1.7 test";

  public final List<String> paths = new CopyOnWriteArrayList<>();
  public final List<String> bodies = new CopyOnWriteArrayList<>();
  private final HttpServer server;
  private volatile int status;
  private volatile String answer;
  private volatile boolean cut;
  private volatile Runnable meanwhile;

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
          meanwhile.run();
          if (cut) {
            ex.close();
            return;
          }
          byte[] body = answer.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(status, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.start();
    reset();
  }

  public void reset() {
    paths.clear();
    bodies.clear();
    cut = false;
    meanwhile = () -> {};
    answer(200, PDF);
  }

  public void answer(int status, String body) {
    this.status = status;
    this.answer = body;
  }

  /** Closes every connection without an answer. */
  public void cut() {
    cut = true;
  }

  /** Runs while the service waits for the PDF. */
  public void meanwhile(Runnable action) {
    meanwhile = action;
  }

  public void register(DynamicPropertyRegistry properties) {
    properties.add("app.renderer-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
  }
}
