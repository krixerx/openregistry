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
  void onlyItsCallersAndItsOwnDependenciesShareANetworkWithIt() throws Exception {
    Map<String, Map<String, Object>> services = services();
    List<String> own = networks(services, "document-service");

    Set<String> neighbours = new TreeSet<>();
    for (String name : services.keySet()) {
      if (networks(services, name).stream().anyMatch(own::contains)) {
        neighbours.add(name);
      }
    }
    neighbours.remove("document-service");
    assertEquals(
        Set.of("backend", "cib7", "document-renderer", "otel-collector", "postgres", "rustfs"),
        neighbours);
    assertFalse(INGRESSES.stream().anyMatch(neighbours::contains));
    assertFalse(services.get("document-service").containsKey("ports"));
  }

  @Test
  void theEngineReachesTheServiceOnANetworkOfTheirOwn() throws Exception {
    Map<String, Map<String, Object>> services = services();
    Set<String> members = new TreeSet<>();
    for (String name : services.keySet()) {
      if (networks(services, name).contains("documents-engine")) {
        members.add(name);
      }
    }
    assertEquals(Set.of("cib7", "document-service"), members);
    Map<?, ?> network = (Map<?, ?>) ((Map<?, ?>) compose().get("networks")).get("documents-engine");
    assertEquals(true, network.get("internal"));
    assertFalse(
        networks(services, "cib7").stream().anyMatch(networks(services, "rustfs")::contains));
  }

  @Test
  void theBackendCannotReachTheStorage() throws Exception {
    Map<String, Map<String, Object>> services = services();
    assertFalse(
        networks(services, "backend").stream().anyMatch(networks(services, "rustfs")::contains));
  }

  @Test
  void onlyTheDocumentServiceReachesTheRendererWhichReachesNothing() throws Exception {
    Map<String, Object> compose = compose();
    Map<String, Map<String, Object>> services = services();
    assertEquals(List.of("documents-render"), networks(services, "document-renderer"));
    assertFalse(services.get("document-renderer").containsKey("ports"));

    Set<String> members = new TreeSet<>();
    for (String name : services.keySet()) {
      if (networks(services, name).contains("documents-render")) {
        members.add(name);
      }
    }
    assertEquals(Set.of("document-renderer", "document-service"), members);
    Map<?, ?> network = (Map<?, ?>) ((Map<?, ?>) compose.get("networks")).get("documents-render");
    assertEquals(true, network.get("internal"));
  }

  private static Map<String, Object> compose() throws Exception {
    return new Yaml().load(Files.readString(Path.of("../deploy/docker-compose.yml")));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Map<String, Object>> services() throws Exception {
    return (Map<String, Map<String, Object>>) compose().get("services");
  }

  @SuppressWarnings("unchecked")
  private static List<String> networks(Map<String, Map<String, Object>> services, String name) {
    return (List<String>) services.get(name).getOrDefault("networks", List.of());
  }
}
