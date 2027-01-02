package com.openregistry.engine.casehistory;

import com.openregistry.engine.language.CaseLanguage;
import com.openregistry.engine.owner.CaseOwner;
import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The variables a case's history may hold: what a policy or form names, plus the system facts
 * (docs/cib7.md, "Case events").
 */
@Component
public class CaseDataAllowlist {

  /** Set by the server. The backend takes the case owner from {@code onBehalfOf}. */
  public static final Set<String> SYSTEM_FACTS =
      Stream.concat(
              Stream.of(
                  "decision",
                  "sendBackReason",
                  VariablePolicy.CASE_NUMBER_VARIABLE,
                  "paymentReceived",
                  VariablePolicy.CERTIFICATE_DOCUMENT_VARIABLE,
                  CaseLanguage.VARIABLE),
              CaseOwner.VARIABLES.stream())
          .collect(Collectors.toUnmodifiableSet());

  public static final String FORMS = "classpath*:processes/*/*.form";

  private static final ObjectMapper JSON = new ObjectMapper();

  private final Map<String, Set<String>> byProcess;

  @Autowired
  public CaseDataAllowlist(VariablePolicyRegistry variablePolicyRegistry) throws IOException {
    this(variablePolicyRegistry, FORMS);
  }

  public CaseDataAllowlist(VariablePolicyRegistry variablePolicyRegistry, String forms)
      throws IOException {
    Map<String, Set<String>> names = new HashMap<>();
    variablePolicyRegistry
        .all()
        .forEach(
            (key, policy) -> {
              Set<String> allowed = new HashSet<>(policy.start());
              policy.forms().values().forEach(allowed::addAll);
              names.put(key, allowed);
            });
    displayed(forms)
        .forEach((key, shown) -> names.computeIfAbsent(key, k -> new HashSet<>()).addAll(shown));
    Map<String, Set<String>> frozen = new HashMap<>();
    names.forEach((key, allowed) -> frozen.put(key, Set.copyOf(allowed)));
    this.byProcess = Map.copyOf(frozen);
  }

  /**
   * What the forms show as read-only text, which the engine no longer holds when a case has ended.
   */
  private static Map<String, Set<String>> displayed(String location) throws IOException {
    Map<String, Set<String>> shown = new HashMap<>();
    for (Resource form : new PathMatchingResourcePatternResolver().getResources(location)) {
      Resource policy = form.createRelative("variable-policy.json");
      if (!policy.exists()) {
        continue;
      }
      String key = read(policy).path("processDefinitionKey").asString(null);
      if (key != null) {
        collect(read(form), shown.computeIfAbsent(key, k -> new HashSet<>()));
      }
    }
    return shown;
  }

  private static void collect(JsonNode container, Set<String> names) {
    for (JsonNode component : container.path("components")) {
      JsonNode name = component.path("openregistry").path("name");
      if ("text".equals(component.path("type").asString(null)) && name.isString()) {
        names.add(name.asString());
      }
      collect(component, names);
    }
  }

  private static JsonNode read(Resource resource) throws IOException {
    try (InputStream in = resource.getInputStream()) {
      return JSON.readTree(in);
    }
  }

  public boolean allows(String processDefinitionKey, String variable) {
    if (variable == null) {
      return false;
    }
    if (SYSTEM_FACTS.contains(variable)) {
      return true;
    }
    Set<String> allowed = processDefinitionKey == null ? null : byProcess.get(processDefinitionKey);
    return allowed != null && allowed.contains(variable);
  }

  public Set<String> allNames() {
    Set<String> all = new HashSet<>(SYSTEM_FACTS);
    byProcess.values().forEach(all::addAll);
    return all;
  }
}
