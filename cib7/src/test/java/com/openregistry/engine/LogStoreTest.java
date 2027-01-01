package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Who reaches the log store, and what its traces may hold (docs/security.md rules 3 and 9). */
class LogStoreTest {

  @Test
  void onlyTheCollectorReachesOpenObserve() throws Exception {
    Map<String, Object> services = map(yaml("../deploy/docker-compose.yml").get("services"));
    assertEquals(Set.of("otel-collector"), neighbours(services, "openobserve"));
    assertEquals(
        List.of("${OPENOBSERVE_HTTP_PORT:-127.0.0.1:9900}:5080"),
        map(services.get("openobserve")).get("ports"));
  }

  @Test
  void onlyTheServicesThatLogReachTheCollector() throws Exception {
    Map<String, Object> services = map(yaml("../deploy/docker-compose.yml").get("services"));
    assertEquals(
        Set.of("backend", "cib7", "document-service", "mcp", "openobserve"),
        neighbours(services, "otel-collector"));
    assertFalse(map(services.get("otel-collector")).containsKey("ports"));
  }

  @Test
  void everyTracePassesTheAllowlistAndTheAllowlistHoldsNoUrl() throws Exception {
    Map<String, Object> collector = yaml("../deploy/openobserve/collector.yaml");
    Map<String, Object> pipelines = map(map(collector.get("service")).get("pipelines"));
    assertTrue(pipelines.containsKey("traces"));
    for (String name : pipelines.keySet()) {
      if (name.startsWith("traces")) {
        List<?> processors = (List<?>) map(pipelines.get(name)).get("processors");
        assertTrue(processors.contains("transform/privacy"), name);
      }
    }
    String statements = map(collector.get("processors")).get("transform/privacy").toString();
    String allowed =
        statements.substring(statements.indexOf("keep_keys(span.attributes")).split("]")[0];
    assertTrue(allowed.contains("\"http.route\""), allowed);
    for (String unsafe : List.of("url.", "http.target", "http.url", "user_agent", "client.")) {
      assertFalse(allowed.contains(unsafe), unsafe);
    }
  }

  private static Set<String> neighbours(Map<String, Object> services, String name) {
    List<?> own = networks(services, name);
    Set<String> found = new TreeSet<>();
    for (String other : services.keySet()) {
      if (!other.equals(name) && networks(services, other).stream().anyMatch(own::contains)) {
        found.add(other);
      }
    }
    return found;
  }

  private static List<?> networks(Map<String, Object> services, String name) {
    return (List<?>) map(services.get(name)).getOrDefault("networks", List.of());
  }

  private static Map<String, Object> yaml(String file) throws Exception {
    return new Yaml().load(Files.readString(Path.of(file)));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return (Map<String, Object>) value;
  }
}
