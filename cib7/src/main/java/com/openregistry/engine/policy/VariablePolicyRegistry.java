package com.openregistry.engine.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.ReservedBeansPlugin;
import com.openregistry.engine.language.CaseLanguage;
import com.openregistry.engine.links.CapabilityLinks;
import com.openregistry.engine.owner.CaseOwner;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Loads every {@code variable-policy.json} at startup and answers "may a client write variable x
 * here?" for {@link VariableWritePolicyFilter}.
 *
 * <p>A process definition without a policy file gets no entry, which the filter treats as "no
 * client may write any variable": a new service whose builder run forgot the policy fails closed,
 * with a log line naming the key, instead of accepting anything. A malformed file, a duplicate key
 * or a policy that lists a name no client may ever write ({@link #NEVER_WRITABLE}) stops the engine
 * from starting, so a bad policy cannot ship.
 */
@Component
public class VariablePolicyRegistry {

  /** Where the pack's policies sit on the classpath. */
  public static final String DEFAULT_LOCATION = "classpath*:processes/*/variable-policy.json";

  private static final Logger LOG = LoggerFactory.getLogger(VariablePolicyRegistry.class);

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Names no policy may list whatever the spec says: the reserved configuration beans, the
   * initiator the engine sets from the authenticated user, the case language it sets at start, and
   * the state the core itself writes for every pack: the co-signing round and party a capability
   * link is bound to (docs/security.md rule 3), the payment facts the backend sets only on a signed
   * provider callback (rule 4), and the case owner of an assisted start.
   */
  static final Set<String> NEVER_WRITABLE;

  static {
    Set<String> names = new LinkedHashSet<>(ReservedBeansPlugin.RESERVED_NAMES);
    names.add("initiator");
    names.add(CaseLanguage.VARIABLE);
    names.add(CapabilityLinks.ROUND_VARIABLE);
    names.add("partyId");
    names.add("applicantToken");
    names.add("paymentReceived");
    names.add("paymentReference");
    names.add("paidAmount");
    // Minted by the engine at start for a policy with a caseNumber section (platform API 3.2).
    names.add(VariablePolicy.CASE_NUMBER_VARIABLE);
    // Set only by the backend's assisted start (BusinessAccountFilter).
    names.addAll(CaseOwner.VARIABLES);
    NEVER_WRITABLE = Set.copyOf(names);
  }

  private final Map<String, VariablePolicy> policies;
  private final Set<String> reportedMissing = ConcurrentHashMap.newKeySet();

  @Autowired
  public VariablePolicyRegistry(
      @Value("${app.variable-policy.locations:" + DEFAULT_LOCATION + "}") String[] locations)
      throws IOException {
    this.policies = load(locations);
  }

  /** Builds a registry from already parsed policies; for tests. */
  VariablePolicyRegistry(Map<String, VariablePolicy> policies) {
    this.policies = Map.copyOf(policies);
  }

  /** The policy for a process definition key, logging once per key when there is none. */
  public Optional<VariablePolicy> forProcess(String processDefinitionKey) {
    VariablePolicy policy =
        processDefinitionKey == null ? null : policies.get(processDefinitionKey);
    if (policy == null && reportedMissing.add(String.valueOf(processDefinitionKey))) {
      LOG.warn(
          "No variable-policy.json for process definition '{}': clients may not write any of its"
              + " variables. Run the service builder to generate the policy.",
          processDefinitionKey);
    }
    return Optional.ofNullable(policy);
  }

  /** Every loaded policy, keyed by process definition key. */
  public Map<String, VariablePolicy> all() {
    return policies;
  }

  public static Map<String, VariablePolicy> load(String... locations) throws IOException {
    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    Map<String, VariablePolicy> loaded = new LinkedHashMap<>();
    for (String location : locations) {
      for (Resource resource : resolver.getResources(location.trim())) {
        VariablePolicy policy;
        try (InputStream in = resource.getInputStream()) {
          policy = parse(JSON.readTree(in), resource.getDescription());
        }
        if (loaded.putIfAbsent(policy.processDefinitionKey(), policy) != null) {
          throw new IllegalStateException(
              "Two variable policies for process definition '"
                  + policy.processDefinitionKey()
                  + "' (second: "
                  + resource.getDescription()
                  + ")");
        }
        LOG.info(
            "Variable policy for '{}': start {}, forms {}",
            policy.processDefinitionKey(),
            policy.start(),
            policy.forms().keySet());
      }
    }
    return loaded;
  }

  public static VariablePolicy parse(JsonNode root, String source) {
    JsonNode key = root.get("processDefinitionKey");
    if (key == null || !key.isTextual() || key.asText().isBlank()) {
      throw new IllegalStateException(source + ": processDefinitionKey is required");
    }
    Set<String> start = names(root.get("start"), source + " start");
    Map<String, Set<String>> forms = new LinkedHashMap<>();
    JsonNode formsNode = root.get("forms");
    if (formsNode != null && !formsNode.isNull()) {
      if (!formsNode.isObject()) {
        throw new IllegalStateException(source + ": forms must be an object");
      }
      Iterator<Map.Entry<String, JsonNode>> fields = formsNode.fields();
      while (fields.hasNext()) {
        Map.Entry<String, JsonNode> form = fields.next();
        forms.put(form.getKey(), names(form.getValue(), source + " form " + form.getKey()));
      }
    }
    Map<String, String> identity = new LinkedHashMap<>();
    JsonNode identityNode = root.get("identity");
    if (identityNode != null && !identityNode.isNull()) {
      if (!identityNode.isObject()) {
        throw new IllegalStateException(source + ": identity must be an object");
      }
      Iterator<Map.Entry<String, JsonNode>> fields = identityNode.fields();
      while (fields.hasNext()) {
        Map.Entry<String, JsonNode> entry = fields.next();
        String attribute = entry.getValue().asText("");
        if (!VariablePolicy.IDENTITY_SOURCES.contains(attribute)) {
          throw new IllegalStateException(
              source
                  + ": identity."
                  + entry.getKey()
                  + " must be one of "
                  + VariablePolicy.IDENTITY_SOURCES);
        }
        if (NEVER_WRITABLE.contains(entry.getKey())) {
          throw new IllegalStateException(
              source + ": '" + entry.getKey() + "' is reserved and cannot be an identity variable");
        }
        identity.put(entry.getKey(), attribute);
      }
    }
    Map<String, Map<String, String>> completedBy =
        completedBy(root.get("completedBy"), source, start, forms, identity);
    return new VariablePolicy(
        key.asText(),
        start,
        forms,
        identity,
        completedBy,
        caseNumber(root, source),
        record(root, source));
  }

  private static final java.util.regex.Pattern RECORD_ENTITY =
      java.util.regex.Pattern.compile("^[a-z][a-z0-9-]{0,40}$");

  /** The optional {@code record}: the entity of the case record, as its data spec names it. */
  private static String record(JsonNode root, String source) {
    JsonNode node = root.get("record");
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isTextual() || !RECORD_ENTITY.matcher(node.asText()).matches()) {
      throw new IllegalStateException(source + ": record must be an entity name");
    }
    return node.asText();
  }

  private static final java.util.regex.Pattern CASE_PREFIX =
      java.util.regex.Pattern.compile("^[A-Z][A-Z0-9-]{0,9}$");

  /**
   * The optional {@code caseNumber} section, exactly {@code {prefix, width}}: an upper-case prefix
   * of at most 10 characters and a width from 1 to 12 digits.
   */
  private static VariablePolicy.CaseNumber caseNumber(JsonNode root, String source) {
    JsonNode node = root.get("caseNumber");
    if (node == null || node.isNull()) {
      return null;
    }
    String where = source + ": caseNumber";
    if (!node.isObject()) {
      throw new IllegalStateException(where + " must be an object {prefix, width}");
    }
    Iterator<String> keys = node.fieldNames();
    while (keys.hasNext()) {
      String k = keys.next();
      if (!k.equals("prefix") && !k.equals("width")) {
        throw new IllegalStateException(where + " has an unknown key '" + k + "'");
      }
    }
    JsonNode prefix = node.get("prefix");
    if (prefix == null || !prefix.isTextual() || !CASE_PREFIX.matcher(prefix.asText()).matches()) {
      throw new IllegalStateException(where + ".prefix must match " + CASE_PREFIX);
    }
    JsonNode width = node.get("width");
    if (width == null || !width.isInt() || width.asInt() < 1 || width.asInt() > 12) {
      throw new IllegalStateException(where + ".width must be an integer from 1 to 12");
    }
    return new VariablePolicy.CaseNumber(prefix.asText(), width.asInt());
  }

  /**
   * The optional {@code completedBy} section: form id to (variable to account attribute). Each
   * variable is set by the engine from the user who completes that form's task, so it must not be
   * writable by any client anywhere in the policy, nor be an identity or reserved variable.
   */
  private static Map<String, Map<String, String>> completedBy(
      JsonNode node,
      String source,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity) {
    Map<String, Map<String, String>> out = new LinkedHashMap<>();
    if (node == null || node.isNull()) {
      return out;
    }
    if (!node.isObject()) {
      throw new IllegalStateException(source + ": completedBy must be an object");
    }
    Set<String> writable = new LinkedHashSet<>(start);
    forms.values().forEach(writable::addAll);
    Iterator<Map.Entry<String, JsonNode>> formEntries = node.fields();
    while (formEntries.hasNext()) {
      Map.Entry<String, JsonNode> form = formEntries.next();
      String formId = form.getKey();
      String where = source + ": completedBy." + form.getKey();
      if (!forms.containsKey(formId)) {
        throw new IllegalStateException(where + " names no form of this policy");
      }
      if (!form.getValue().isObject()) {
        throw new IllegalStateException(where + " must be an object");
      }
      Map<String, String> variables = new LinkedHashMap<>();
      Iterator<Map.Entry<String, JsonNode>> entries = form.getValue().fields();
      while (entries.hasNext()) {
        Map.Entry<String, JsonNode> entry = entries.next();
        String variable = entry.getKey();
        String attribute = entry.getValue().asText("");
        if (!VariablePolicy.COMPLETED_BY_SOURCES.contains(attribute)) {
          throw new IllegalStateException(
              where + "." + variable + " must be one of " + VariablePolicy.COMPLETED_BY_SOURCES);
        }
        if (NEVER_WRITABLE.contains(variable) || identity.containsKey(variable)) {
          throw new IllegalStateException(
              where + ": '" + variable + "' is reserved or an identity variable");
        }
        if (writable.contains(variable)) {
          throw new IllegalStateException(
              where
                  + ": '"
                  + variable
                  + "' is set from the user who completes the task, so no client may write it");
        }
        variables.put(variable, attribute);
      }
      out.put(formId, variables);
    }
    return out;
  }

  private static Set<String> names(JsonNode node, String where) {
    Set<String> names = new LinkedHashSet<>();
    if (node == null || node.isNull()) {
      return names;
    }
    if (!node.isArray()) {
      throw new IllegalStateException(where + ": must be an array of variable names");
    }
    for (JsonNode element : node) {
      if (!element.isTextual() || element.asText().isBlank()) {
        throw new IllegalStateException(where + ": every entry must be a variable name");
      }
      String name = element.asText();
      if (NEVER_WRITABLE.contains(name)) {
        throw new IllegalStateException(
            where + ": '" + name + "' is reserved and can never be written by a client");
      }
      names.add(name);
    }
    return names;
  }
}
