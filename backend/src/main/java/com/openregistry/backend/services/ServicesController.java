package com.openregistry.backend.services;

import com.openregistry.backend.engine.EngineClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Comparator;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The services anyone may see before signing in. Read as the service account, because the engine
 * takes no anonymous calls.
 */
@RestController
@Tag(name = "Services")
public class ServicesController {

  private final EngineClient engineClient;

  public ServicesController(EngineClient engineClient) {
    this.engineClient = engineClient;
  }

  @GetMapping("/api/public/services")
  @Operation(
      summary = "List the services a person can start",
      description =
          "The latest version of every active service, sorted by name. "
              + "Anonymous: it is shown before anyone signs in. Start one with POST "
              + "/api/forms/processes/{processKey}/start, using its key.")
  public List<Service> services() {
    return engineClient.latestProcessDefinitions().stream()
        .filter(d -> !d.path("suspended").asBoolean(false))
        .map(
            d ->
                new Service(
                    d.path("id").asText(),
                    d.path("key").asText(),
                    d.path("name").isTextual() ? d.path("name").asText() : null,
                    d.path("version").asInt()))
        .sorted(
            Comparator.comparing((Service s) -> s.name() == null ? s.key() : s.name())
                .thenComparing(Service::key))
        .toList();
  }

  public record Service(String id, String key, String name, int version) {}
}
