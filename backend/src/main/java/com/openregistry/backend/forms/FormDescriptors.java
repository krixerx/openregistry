package com.openregistry.backend.forms;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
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
import tools.jackson.databind.ObjectMapper;

/**
 * The generated form descriptors ({@code forms/<service>.yaml}): per process, which fields of each
 * form go to the case record, which are the owner's identity, which go to the engine and which the
 * form reads. Refuses to start on a field in two lists or an engine field the engine's variable
 * policy does not let a client write.
 */
@Component
public class FormDescriptors {

  private static final Logger LOG = LoggerFactory.getLogger(FormDescriptors.class);

  static final int PLATFORM = 1;
  private static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
  private static final Pattern FORM_ID = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");
  private static final Pattern ENTITY = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

  /** One process's descriptor; {@code record} is the case record's entity, or null. */
  public record Descriptor(
      String process, String record, List<String> startEngine, Map<String, Form> forms) {

    public Optional<Form> form(String formId) {
      return Optional.ofNullable(forms.get(formId));
    }
  }

  /** One form's fields by destination. */
  public record Form(
      List<String> record, List<String> identity, List<String> engine, List<String> reads) {

    /** Whether submitting this form writes the case record. */
    public boolean recordBacked() {
      return !record.isEmpty();
    }
  }

  private final Map<String, Descriptor> byProcess;

  public FormDescriptors(
      @Value("${app.forms.locations:classpath*:forms/*.yaml}") String[] locations,
      @Value("${app.forms.policies:classpath*:processes/*/variable-policy.json}") String[] policies)
      throws IOException {
    this.byProcess = load(locations, policies);
    LOG.info("Form descriptors: {}", byProcess.keySet());
  }

  /** The descriptor of a process, or empty when its forms all pass straight to the engine. */
  public Optional<Descriptor> forProcess(String processDefinitionKey) {
    return processDefinitionKey == null
        ? Optional.empty()
        : Optional.ofNullable(byProcess.get(processDefinitionKey));
  }

  public Map<String, Descriptor> all() {
    return byProcess;
  }

  static Map<String, Descriptor> load(String[] locations, String[] policyLocations)
      throws IOException {
    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    Map<String, Policy> policies = loadPolicies(resolver, policyLocations);
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    Map<String, Descriptor> loaded = new LinkedHashMap<>();
    for (String location : locations) {
      for (Resource resource : resolver.getResources(location.trim())) {
        Object document;
        try (InputStream in = resource.getInputStream()) {
          document = yaml.load(in);
        }
        Descriptor descriptor;
        try {
          descriptor = parse(document);
          check(descriptor, policies.get(descriptor.process()));
        } catch (RuntimeException e) {
          throw new IllegalStateException(
              "Form descriptor " + resource + " is invalid: " + e.getMessage(), e);
        }
        if (loaded.putIfAbsent(descriptor.process(), descriptor) != null) {
          throw new IllegalStateException(
              "Two form descriptors for '" + descriptor.process() + "' (second: " + resource + ")");
        }
      }
    }
    return Map.copyOf(loaded);
  }

  record Policy(Set<String> start, Map<String, Set<String>> forms) {}

  private static Map<String, Policy> loadPolicies(
      PathMatchingResourcePatternResolver resolver, String[] locations) throws IOException {
    ObjectMapper json = new ObjectMapper();
    Map<String, Policy> policies = new HashMap<>();
    for (String location : locations) {
      for (Resource resource : resolver.getResources(location.trim())) {
        JsonNode node;
        try (InputStream in = resource.getInputStream()) {
          node = json.readTree(in);
        }
        Map<String, Set<String>> forms = new HashMap<>();
        for (Map.Entry<String, JsonNode> form : node.path("forms").properties()) {
          forms.put(form.getKey(), names(form.getValue()));
        }
        policies.put(
            node.path("processDefinitionKey").asString(""),
            new Policy(names(node.path("start")), forms));
      }
    }
    return policies;
  }

  private static Set<String> names(JsonNode array) {
    Set<String> names = new HashSet<>();
    array.forEach(n -> names.add(n.asString()));
    return names;
  }

  static Descriptor parse(Object document) {
    Map<String, Object> root = map(document, "the document");
    if (!(root.get("platform") instanceof Integer p) || p != PLATFORM) {
      throw new IllegalArgumentException(
          "platform must be " + PLATFORM + ", was " + root.get("platform"));
    }
    String process = checked(root.get("process"), NAME, "process");
    String record =
        root.get("record") == null ? null : checked(root.get("record"), ENTITY, "record");
    List<String> startEngine =
        root.get("start") == null
            ? List.of()
            : fields(map(root.get("start"), "start").get("engine"), "start.engine");
    Map<String, Form> forms = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : map(root.get("forms"), "forms").entrySet()) {
      String id = checked(e.getKey(), FORM_ID, "form id");
      Map<String, Object> spec = map(e.getValue(), "form " + id);
      forms.put(
          id,
          new Form(
              fields(spec.get("record"), id + ".record"),
              fields(spec.get("identity"), id + ".identity"),
              fields(spec.get("engine"), id + ".engine"),
              fields(spec.get("reads"), id + ".reads")));
    }
    return new Descriptor(process, record, startEngine, Map.copyOf(forms));
  }

  private static void check(Descriptor d, Policy policy) {
    if (policy == null) {
      throw new IllegalArgumentException("no variable policy for process " + d.process());
    }
    if (!policy.start().containsAll(d.startEngine())) {
      throw new IllegalArgumentException("a start engine field is not in the engine's policy");
    }
    boolean anyRecord = false;
    for (Map.Entry<String, Form> e : d.forms().entrySet()) {
      Form form = e.getValue();
      Set<String> seen = new HashSet<>();
      for (List<String> list : List.of(form.record(), form.identity(), form.engine())) {
        for (String field : list) {
          if (!seen.add(field)) {
            throw new IllegalArgumentException(
                "field " + field + " of form " + e.getKey() + " is in two lists");
          }
        }
      }
      Set<String> allowed = policy.forms().getOrDefault(e.getKey(), Set.of());
      for (String field : form.engine()) {
        if (!allowed.contains(field)) {
          throw new IllegalArgumentException(
              "engine field "
                  + field
                  + " of form "
                  + e.getKey()
                  + " is not in the engine's policy");
        }
      }
      boolean usesRecord = !form.record().isEmpty() || !form.identity().isEmpty();
      List<String> fromRecord = new ArrayList<>(form.reads());
      fromRecord.removeAll(form.engine());
      if ((usesRecord || !fromRecord.isEmpty()) && d.record() == null) {
        throw new IllegalArgumentException(
            "form " + e.getKey() + " uses record fields but the descriptor names no record");
      }
      anyRecord |= !form.record().isEmpty();
    }
    if (d.record() != null && !anyRecord) {
      throw new IllegalArgumentException("record " + d.record() + " is written by no form");
    }
  }

  private static List<String> fields(Object node, String what) {
    if (node == null) {
      return List.of();
    }
    if (!(node instanceof List<?> list)) {
      throw new IllegalArgumentException(what + " must be a list");
    }
    List<String> fields = new ArrayList<>();
    for (Object item : list) {
      fields.add(checked(item, NAME, what));
    }
    return List.copyOf(fields);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object node, String what) {
    if (!(node instanceof Map<?, ?> m)) {
      throw new IllegalArgumentException(what + " must be a mapping");
    }
    return (Map<String, Object>) m;
  }

  private static String checked(Object value, Pattern pattern, String what) {
    if (!(value instanceof String s) || !pattern.matcher(s).matches()) {
      throw new IllegalArgumentException(what + " is missing or malformed: " + value);
    }
    return s;
  }
}
