package com.openregistry.engine.pack;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Checks a request to {@code POST /v1/documents} the way the document service does: its template,
 * who may use it, the languages and the data against the template's schema.
 */
final class DocumentRequests {

  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*");

  private DocumentRequests() {}

  static List<String> problems(String at, JsonNode request) throws IOException {
    String template = request.path("template").asText();
    Path folder = RepoPaths.DOCUMENT_SERVICE.resolve("documents");
    Path descriptor = folder.resolve(template + ".yaml");
    if (!NAME.matcher(template).matches() || !Files.isRegularFile(descriptor)) {
      return List.of(at + ": the document service has no template '" + template + "'");
    }
    Map<?, ?> declared =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(descriptor));
    if (!((List<?>) declared.get("callers")).contains("engine")) {
      return List.of(at + ": the engine may not use template " + template);
    }
    if (!((List<?>) declared.get("owners")).contains(request.at("/owner/type").asText())) {
      return List.of(at + ": template " + template + " is not made for this owner type");
    }
    if (request.has("language")
        && !((Map<?, ?>) declared.get("filename")).containsKey(request.get("language").asText())) {
      return List.of(at + ": template " + template + " is not made in " + request.get("language"));
    }
    return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        .getSchema(Files.readString(folder.resolve(template + ".schema.json")), InputFormat.JSON)
        .validate(request.path("data").toString(), InputFormat.JSON)
        .stream()
        .map(e -> at + ": data " + e.getInstanceLocation() + " " + e.getMessage())
        .toList();
  }
}
