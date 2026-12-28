package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Which containers of the deploy kit can reach the engine (docs/security.md rule 8). */
class EngineNetworkTest {

  @Test
  void onlyTheBackendIsReachableFromAnIngressAndReachesTheEngine() throws Exception {
    Map<String, Map<String, Object>> services = services();
    List<String> engine = networks(services, "cib7");
    assertFalse(engine.contains("edge"));

    Set<String> both = new TreeSet<>();
    for (String name : services.keySet()) {
      List<String> own = networks(services, name);
      if (own.contains("edge") && own.stream().anyMatch(engine::contains)) {
        both.add(name);
      }
    }
    assertEquals(Set.of("backend"), both);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Map<String, Object>> services() throws Exception {
    Map<String, Object> compose =
        new Yaml().load(Files.readString(Path.of("../deploy/docker-compose.yml")));
    return (Map<String, Map<String, Object>>) compose.get("services");
  }

  @SuppressWarnings("unchecked")
  private static List<String> networks(Map<String, Map<String, Object>> services, String name) {
    return (List<String>) services.get(name).getOrDefault("networks", List.of());
  }
}
