package com.openregistry.backend.forms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Checks form values against the engine's full form schemas before anything is written. The one
 * class that touches the validator's Jackson 2; values cross in and failures out as text.
 */
@Component
public class FormSchemas {

  private static final Logger LOG = LoggerFactory.getLogger(FormSchemas.class);
  private static final ObjectMapper JSON = new ObjectMapper();
  static final String CORE_ID = "https://companylab.ai/schemas/core/v1.json";
  private static final String CORE_RESOURCE = "schemas/core-v1.json";

  /** The {@code x-form} of a process's start-variable schema. */
  public static final String START = "start";

  private record Key(String process, String form) {}

  private record Pair(Schema full, Schema draft) {}

  private final Map<Key, Pair> schemas;

  public FormSchemas(
      @Value("${app.forms.schemas:classpath*:processes/*/schemas/*.json}") String[] locations)
      throws IOException {
    this.schemas = load(locations);
    LOG.info("Loaded {} form value schema(s)", schemas.size());
  }

  /** Whether the engine ships a value schema for this form. */
  public boolean has(String process, String formId) {
    return schemas.containsKey(new Key(process, formId));
  }

  /**
   * The failed rules of a submission ({@code $.field: rule}), empty when it is valid or the form
   * has no schema. A draft may leave out any field; what it sends must still be a valid value.
   */
  public List<String> violations(String process, String formId, String valuesJson, boolean draft) {
    Pair pair = schemas.get(new Key(process, formId));
    if (pair == null) {
      return List.of();
    }
    JsonNode values;
    try {
      values = JSON.readTree(valuesJson);
    } catch (IOException e) {
      return List.of("$: not a JSON object");
    }
    if (draft && values instanceof ObjectNode object) {
      Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
      while (fields.hasNext()) {
        JsonNode value = fields.next().getValue();
        if (value.isNull()
            || (value.isTextual() && value.asText().isBlank())
            || (value.isArray() && value.isEmpty())) {
          fields.remove();
        }
      }
    }
    Schema schema = draft ? pair.draft() : pair.full();
    return schema.validate(values).stream().map(Error::toString).toList();
  }

  static Map<Key, Pair> load(String... locations) throws IOException {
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
    Map<Key, Pair> loaded = new LinkedHashMap<>();
    for (String location : locations) {
      for (Resource resource : resolver.getResources(location.trim())) {
        JsonNode node;
        try (InputStream in = resource.getInputStream()) {
          node = JSON.readTree(in);
        }
        if (!(node instanceof ObjectNode rules)) {
          throw new IllegalStateException("Form schema " + resource + " is not a JSON object");
        }
        if ("engine".equals(node.path("x-scope").asText(""))) {
          continue;
        }
        String process = node.path("x-process").asText("");
        String form = node.path("x-form").asText("");
        if (process.isBlank() || form.isBlank()) {
          throw new IllegalStateException(
              "Form schema " + resource + " must name its process and form in x-process/x-form");
        }
        Key key = new Key(process, form);
        if (loaded.containsKey(key)) {
          throw new IllegalStateException("Two form schemas for " + process + "/" + form);
        }
        ObjectNode full = rules.deepCopy();
        full.remove(List.of("x-process", "x-form", "x-scope"));
        ObjectNode draft = full.deepCopy();
        relax(draft);
        String base = "https://companylab.ai/schemas/pack/" + process + "/" + form;
        try {
          Schema fullSchema = registry.getSchema(SchemaLocation.of(base + ".json"), full);
          Schema draftSchema = registry.getSchema(SchemaLocation.of(base + ".draft.json"), draft);
          fullSchema.initializeValidators();
          draftSchema.initializeValidators();
          loaded.put(key, new Pair(fullSchema, draftSchema));
        } catch (RuntimeException e) {
          throw new IllegalStateException("Form schema " + resource + " does not compile", e);
        }
      }
    }
    return Map.copyOf(loaded);
  }

  /** Drops what a half-filled form cannot meet yet: required names, list sizes and contents. */
  private static void relax(JsonNode node) {
    if (node instanceof ObjectNode object) {
      object.remove(List.of("required", "minItems", "contains"));
      object.forEach(FormSchemas::relax);
    } else if (node instanceof ArrayNode array) {
      array.forEach(FormSchemas::relax);
    }
  }
}
