package com.openregistry.documents.templates;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.DocumentCategories;
import com.openregistry.documents.records.OwnerType;
import com.openregistry.documents.rendering.DocumentMarks;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the approved templates' descriptors, {@code documents/<name>.yaml}, and their schemas. */
@Component
public class DocumentTemplates {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentTemplates.class);
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,62}");
  private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2}");
  private static final Set<String> KEYS =
      Set.of("platform", "category", "callers", "owners", "marks", "filename");

  private final Map<String, DocumentTemplate> templates = new TreeMap<>();
  private final DocumentCategories documentCategories;
  private final JsonMapper jsonMapper;

  public DocumentTemplates(
      @Value("${app.documents.templates:classpath*:documents/*.yaml}") String location,
      DocumentCategories documentCategories,
      JsonMapper jsonMapper)
      throws IOException {
    this.documentCategories = documentCategories;
    this.jsonMapper = jsonMapper;
    for (Resource resource : new PathMatchingResourcePatternResolver().getResources(location)) {
      DocumentTemplate template;
      try {
        template = read(resource);
      } catch (RuntimeException e) {
        throw new IllegalStateException(resource + " is invalid: " + e.getMessage(), e);
      }
      if (templates.putIfAbsent(template.name(), template) != null) {
        throw new IllegalStateException("Two descriptors for " + template.name());
      }
    }
    LOG.info("Document templates: {}", templates.keySet());
  }

  public Optional<DocumentTemplate> find(String name) {
    return Optional.ofNullable(templates.get(name));
  }

  public Collection<DocumentTemplate> all() {
    return templates.values();
  }

  private DocumentTemplate read(Resource resource) throws IOException {
    String name = resource.getFilename().replaceFirst("\\.yaml$", "");
    require(NAME.matcher(name).matches(), "its name is not lowercase-kebab");
    Map<?, ?> root;
    try (InputStream in = resource.getInputStream()) {
      root = map(new Yaml(new SafeConstructor(new LoaderOptions())).load(in), "the file");
    }
    for (Object key : root.keySet()) {
      require(KEYS.contains(String.valueOf(key)), "unknown key '" + key + "'");
    }
    require(Integer.valueOf(1).equals(root.get("platform")), "platform is not 1");
    String category = String.valueOf(root.get("category"));
    require(
        documentCategories.isSystem(category), "category is no system category of documents.json");
    String markColour = markColour(root);
    JsonNode data;
    try (InputStream in = resource.createRelative(name + ".schema.json").getInputStream()) {
      data = jsonMapper.readTree(in);
    }
    requireTokenOnlyForMarks(data, markColour != null);
    return new DocumentTemplate(
        name,
        category,
        values(root, "callers", v -> Caller.valueOf(v.toUpperCase(Locale.ROOT))),
        values(root, "owners", v -> OwnerType.valueOf(v.toUpperCase(Locale.ROOT))),
        markColour,
        filenames(root),
        schema(data));
  }

  private static String markColour(Map<?, ?> root) {
    if (!root.containsKey("marks")) {
      return null;
    }
    Map<?, ?> marks = map(root.get("marks"), "marks");
    require(marks.keySet().equals(Set.of("colour")), "marks has exactly the key colour");
    String colour = String.valueOf(marks.get("colour"));
    require(DocumentMarks.isColour(colour), "marks.colour is not #rrggbb");
    return colour;
  }

  private static Map<String, String> filenames(Map<?, ?> root) {
    Map<String, String> filenames = new LinkedHashMap<>();
    map(root.get("filename"), "filename")
        .forEach((language, pattern) -> filenames.put(language.toString(), pattern.toString()));
    require(filenames.containsKey(DocumentTemplate.DEFAULT_LANGUAGE), "filename has no en");
    filenames.forEach(
        (language, pattern) -> {
          require(LANGUAGE.matcher(language).matches(), "filename." + language + " is no language");
          require(pattern.endsWith(".pdf"), "filename." + language + " does not end with .pdf");
          String fixed = DocumentTemplate.FIELD.matcher(pattern).replaceAll("");
          require(
              !fixed.contains("{") && !fixed.contains("}"),
              "filename." + language + " has a field that is no name");
        });
    return Map.copyOf(filenames);
  }

  private static Schema schema(JsonNode data) {
    Schema schema =
        SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(data);
    schema.initializeValidators();
    return schema;
  }

  /** The QR code needs the token, and nothing else may ask for it. */
  private static void requireTokenOnlyForMarks(JsonNode data, boolean marks) {
    JsonNode certificate = data.at("/properties/certificate");
    boolean known = certificate.at("/properties/token").isObject();
    boolean required =
        lists(data.get("required"), "certificate") && lists(certificate.get("required"), "token");
    require(
        marks ? known && required : !known,
        marks ? "marks need a required certificate.token" : "certificate.token needs marks");
  }

  private static boolean lists(JsonNode required, String name) {
    return required != null
        && required.valueStream().anyMatch(value -> name.equals(value.asString()));
  }

  private static <T> Set<T> values(Map<?, ?> root, String key, Function<String, T> parse) {
    require(root.get(key) instanceof List<?> list && !list.isEmpty(), key + " is no list");
    return ((List<?>) root.get(key))
        .stream().map(v -> parse.apply(v.toString())).collect(Collectors.toUnmodifiableSet());
  }

  private static Map<?, ?> map(Object value, String what) {
    require(value instanceof Map<?, ?>, what + " is no object");
    return (Map<?, ?>) value;
  }

  private static void require(boolean holds, String otherwise) {
    if (!holds) {
      throw new IllegalArgumentException(otherwise);
    }
  }
}
