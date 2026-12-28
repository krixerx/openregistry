package com.openregistry.engine.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Loads the services' form schemas and checks submitted values against them. A broken schema stops
 * the engine (docs/cib7.md, "Value schemas").
 */
@Component
public class FormSchemaRegistry {

  private static final Logger LOG = LoggerFactory.getLogger(FormSchemaRegistry.class);

  private static final ObjectMapper JSON = new ObjectMapper();

  static final String CORE_ID = "https://companylab.ai/schemas/core/v1.json";

  private static final String CORE_RESOURCE = "schemas/core-v1.json";

  public static final String START = "start";

  private record Key(String process, String form) {}

  private record Loaded(Map<Key, Schema> checked, Map<Key, Schema> full) {}

  private final Map<Key, Schema> schemas;
  private final Map<Key, Schema> full;

  @Autowired
  public FormSchemaRegistry(
      @Value("${app.form-schemas.locations:classpath*:processes/*/schemas/*.json}")
          String[] locations)
      throws IOException {
    Loaded loaded = loadBoth(locations);
    this.schemas = loaded.checked();
    this.full = loaded.full();
  }

  /** What the engine checks: for a form with a case record, only the fields the engine receives. */
  public Optional<Schema> forForm(String processDefinitionKey, String formId) {
    return Optional.ofNullable(schemas.get(new Key(processDefinitionKey, formId)));
  }

  /** The whole form's schema, which the backend's form gateway and MCP check. */
  public Optional<Schema> fullForm(String processDefinitionKey, String formId) {
    return Optional.ofNullable(full.get(new Key(processDefinitionKey, formId)));
  }

  public Optional<Schema> forStart(String processDefinitionKey) {
    return forForm(processDefinitionKey, START);
  }

  /** One message per failed rule, as {@code $.field: rule}. */
  public static List<String> violations(Schema schema, JsonNode values) {
    return schema.validate(values).stream().map(Error::toString).toList();
  }

  static Map<Key, Schema> load(String... locations) throws IOException {
    return loadBoth(locations).checked();
  }

  private static Loaded loadBoth(String... locations) throws IOException {
    String core;
    try (InputStream in = new ClassPathResource(CORE_RESOURCE).getInputStream()) {
      core = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    SchemaRegistry registry =
        SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12,
            builder ->
                builder.schemaLoader(
                    loader -> loader.resourceLoaders(r -> r.resources(Map.of(CORE_ID, core)))));

    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    Map<Key, Schema> loaded = new LinkedHashMap<>();
    Map<Key, Schema> engineScoped = new LinkedHashMap<>();
    for (String location : locations) {
      for (Resource resource : resolver.getResources(location.trim())) {
        JsonNode node;
        try (InputStream in = resource.getInputStream()) {
          node = JSON.readTree(in);
        }
        if (node == null || !node.isObject()) {
          throw new IllegalStateException("Form schema " + resource + " is not a JSON object");
        }
        String process = node.path("x-process").asText("");
        String form = node.path("x-form").asText("");
        if (process.isBlank() || form.isBlank()) {
          throw new IllegalStateException(
              "Form schema " + resource + " must name its process and form in x-process/x-form");
        }
        Key key = new Key(process, form);
        String scope = node.path("x-scope").asText("");
        if (!scope.isEmpty() && !"engine".equals(scope)) {
          throw new IllegalStateException("Form schema " + resource + " has an unknown x-scope");
        }
        Map<Key, Schema> target = scope.isEmpty() ? loaded : engineScoped;
        if (target.containsKey(key)) {
          throw new IllegalStateException(
              "Two form schemas for " + process + "/" + form + " (second: " + resource + ")");
        }
        // The validator would warn about these unknown keywords.
        ObjectNode rules = node.deepCopy();
        rules.remove("x-process");
        rules.remove("x-form");
        rules.remove("x-scope");
        Schema schema;
        try {
          schema =
              registry.getSchema(
                  SchemaLocation.of(
                      "https://companylab.ai/schemas/pack/"
                          + process
                          + "/"
                          + form
                          + (scope.isEmpty() ? "" : "." + scope)
                          + ".json"),
                  rules);
          schema.initializeValidators();
        } catch (RuntimeException e) {
          throw new IllegalStateException("Form schema " + resource + " does not compile", e);
        }
        target.put(key, schema);
      }
    }
    Map<Key, Schema> full = Map.copyOf(loaded);
    loaded.putAll(engineScoped);
    LOG.info("Loaded {} form value schema(s)", loaded.size());
    return new Loaded(Map.copyOf(loaded), full);
  }
}
