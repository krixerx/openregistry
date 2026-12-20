package com.openregistry.engine;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An in-memory domain registry on loopback for every engine context test, so a service whose start
 * writes its case record can start without the real one. It keeps what {@code update_<entity>}
 * writes, answers {@code get_<entity>} with it, and {@code facts_<entity>} with what a test set
 * through {@link #facts}; every other function, and a case it does not know, answers 404.
 */
public final class StubDomainRegistry {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Map<String, ObjectNode> ROWS = new ConcurrentHashMap<>();
  private static final Map<String, ObjectNode> FACTS = new ConcurrentHashMap<>();
  private static final List<String> CALLS = new CopyOnWriteArrayList<>();
  private static final HttpServer SERVER = start();

  private StubDomainRegistry() {}

  public static String baseUrl() {
    return "http://127.0.0.1:" + SERVER.getAddress().getPort();
  }

  /** The row {@code update_} calls built up for a case, or null. */
  public static ObjectNode row(String entity, String caseId) {
    return ROWS.get(entity + "/" + caseId);
  }

  /** Stores a row as if the backend had submitted it. */
  public static void row(String entity, String caseId, ObjectNode row) {
    ObjectNode copy = row.deepCopy();
    copy.put("caseId", caseId);
    ROWS.put(entity + "/" + caseId, copy);
  }

  /** What {@code facts_<entity>} answers for a case. */
  public static void facts(String entity, String caseId, ObjectNode facts) {
    ObjectNode copy = facts.deepCopy();
    copy.put("caseId", caseId);
    FACTS.put(entity + "/" + caseId, copy);
  }

  /** Every call so far, as {@code "<path> <case id> <Authorization>"}. */
  public static List<String> calls() {
    return List.copyOf(CALLS);
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", StubDomainRegistry::answer);
      server.start();
      return server;
    } catch (IOException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private static void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    JsonNode request;
    try {
      request = JSON.readTree(exchange.getRequestBody().readAllBytes());
    } catch (RuntimeException e) {
      request = JSON.createObjectNode();
    }
    String caseId = request.path("case_id").asString("");
    String auth = String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"));
    CALLS.add(path + " " + caseId + " " + auth);
    int status = 404;
    String body = "{\"code\":\"PT404\",\"message\":\"not_found\"}";
    if (path.startsWith("/rpc/update_")) {
      String key = entity(path, "/rpc/update_") + "/" + caseId;
      ObjectNode row = ROWS.computeIfAbsent(key, k -> JSON.createObjectNode());
      if (request.path("row").isObject()) {
        row.setAll((ObjectNode) request.path("row"));
      }
      row.put("caseId", caseId);
      status = 200;
      body = row.toString();
    } else if (path.startsWith("/rpc/get_")) {
      ObjectNode row = ROWS.get(entity(path, "/rpc/get_") + "/" + caseId);
      if (row != null) {
        status = 200;
        body = row.toString();
      }
    } else if (path.startsWith("/rpc/facts_")) {
      ObjectNode facts = FACTS.get(entity(path, "/rpc/facts_") + "/" + caseId);
      if (facts != null) {
        status = 200;
        body = facts.toString();
      }
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private static String entity(String path, String prefix) {
    return path.substring(prefix.length()).replace('_', '-');
  }

  /**
   * Points {@code REGISTRY_URL} at the stub, below every other property source, so a test's own
   * {@code @DynamicPropertySource} stub still wins.
   */
  public static final class Initializer
      implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
      context
          .getEnvironment()
          .getPropertySources()
          .addLast(new MapPropertySource("stubDomainRegistry", Map.of("REGISTRY_URL", baseUrl())));
    }
  }
}
