package com.openregistry.documents;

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

/** Which containers of the deploy kit can reach the service (docs/security.md rule 9). */
class NetworkTest {

  private static final Set<String> INGRESSES =
      Set.of("traefik", "frontend", "backoffice", "mobile", "mcp");

  @Test
  void onlyTheBackendAndTheServicesOwnDependenciesShareANetworkWithIt() throws Exception {
    Map<String, Map<String, Object>> services = services();
    List<String> own = networks(services, "document-service");

    Set<String> neighbours = new TreeSet<>();
    for (String name : services.keySet()) {
      if (networks(services, name).stream().anyMatch(own::contains)) {
        neighbours.add(name);
      }
    }
    neighbours.remove("document-service");
    assertEquals(Set.of("backend", "graylog", "postgres", "rustfs"), neighbours);
    assertFalse(INGRESSES.stream().anyMatch(neighbours::contains));
    assertFalse(services.get("document-service").containsKey("ports"));
  }

  @Test
  void theBackendCannotReachTheStorage() throws Exception {
    Map<String, Map<String, Object>> services = services();
    assertFalse(
        networks(services, "backend").stream().anyMatch(networks(services, "rustfs")::contains));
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
