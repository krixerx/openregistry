package com.openregistry.engine.casehistory;

import com.openregistry.engine.language.CaseLanguage;
import com.openregistry.engine.owner.CaseOwner;
import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The variables a case's history may hold (docs/cib7.md, "Case events"): what the service's
 * variable policy lets a client write at start or in any form, plus the fixed system facts the
 * views need. Every other variable, tokens and consent state included, never reaches the outbox.
 */
@Component
public class CaseDataAllowlist {

  /**
   * The system-owned facts the case views read; set server-side, never by a client. The assisted
   * start's owner, operator, personal code and contact snapshot are among them because the history
   * handler reads no variables itself: the backend takes the owner from {@code onBehalfOf}.
   */
  public static final Set<String> SYSTEM_FACTS =
      Stream.concat(
              Stream.of(
                  "decision",
                  "sendBackReason",
                  VariablePolicy.CASE_NUMBER_VARIABLE,
                  "paymentReceived",
                  CaseLanguage.VARIABLE),
              CaseOwner.VARIABLES.stream())
          .collect(Collectors.toUnmodifiableSet());

  private final Map<String, Set<String>> byProcess;

  public CaseDataAllowlist(VariablePolicyRegistry policies) {
    Map<String, Set<String>> names = new HashMap<>();
    policies
        .all()
        .forEach(
            (key, policy) -> {
              Set<String> allowed = new HashSet<>(policy.start());
              policy.forms().values().forEach(allowed::addAll);
              names.put(key, Set.copyOf(allowed));
            });
    this.byProcess = Map.copyOf(names);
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

  /** Every name some service lets through, the system facts included. */
  public Set<String> allNames() {
    Set<String> all = new HashSet<>(SYSTEM_FACTS);
    byProcess.values().forEach(all::addAll);
    return all;
  }
}
