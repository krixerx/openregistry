package com.openregistry.engine.identity;

import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.cibseven.bpm.engine.identity.User;

/**
 * Which variables of each service come from the signed-in user, from the {@code identity} section
 * of its {@code variable-policy.json}. Set at start and checked again on completion.
 */
public final class IdentityFieldRegistry {

  public enum Source {
    GIVEN_NAME,
    FAMILY_NAME,
    /** Joined by a space, or the one that is set. */
    FULL_NAME,
    EMAIL,
    /** The login name; only for {@code completedBy}. */
    USER_ID;

    static Source of(String attribute) {
      return switch (attribute) {
        case "givenName" -> GIVEN_NAME;
        case "familyName" -> FAMILY_NAME;
        case "fullName" -> FULL_NAME;
        case "email" -> EMAIL;
        case "userId" -> USER_ID;
        default -> throw new IllegalArgumentException("Not an identity attribute: " + attribute);
      };
    }

    /** Trimmed, and never null. */
    public String resolve(User user) {
      String first = nullToEmpty(user.getFirstName()).trim();
      String last = nullToEmpty(user.getLastName()).trim();
      return switch (this) {
        case GIVEN_NAME -> first;
        case FAMILY_NAME -> last;
        case FULL_NAME -> (first + " " + last).trim();
        case EMAIL -> nullToEmpty(user.getEmail()).trim();
        case USER_ID -> nullToEmpty(user.getId()).trim();
      };
    }

    /** Emails match in any case, names exactly. */
    public boolean matches(String trusted, String submitted) {
      String actual = submitted == null ? "" : submitted.trim();
      return this == EMAIL ? trusted.equalsIgnoreCase(actual) : trusted.equals(actual);
    }
  }

  /** On first use, because the listeners are not Spring beans. */
  private static final class Holder {
    static final Map<String, Map<String, Source>> BINDINGS = fromPolicies(load());

    private static Collection<VariablePolicy> load() {
      try {
        return VariablePolicyRegistry.load(VariablePolicyRegistry.DEFAULT_LOCATION).values();
      } catch (IOException e) {
        throw new UncheckedIOException("variable policies are not readable", e);
      }
    }
  }

  static Map<String, Map<String, Source>> fromPolicies(Collection<VariablePolicy> policies) {
    Map<String, Map<String, Source>> bindings = new LinkedHashMap<>();
    for (VariablePolicy policy : policies) {
      Map<String, Source> map = new LinkedHashMap<>();
      policy.identity().forEach((variable, attribute) -> map.put(variable, Source.of(attribute)));
      if (!map.isEmpty()) {
        bindings.put(policy.processDefinitionKey(), Collections.unmodifiableMap(map));
      }
    }
    return Collections.unmodifiableMap(bindings);
  }

  private IdentityFieldRegistry() {}

  /** Process key to form id to variable to source. */
  static Map<String, Map<String, Map<String, Source>>> completedByFromPolicies(
      Collection<VariablePolicy> policies) {
    Map<String, Map<String, Map<String, Source>>> bindings = new LinkedHashMap<>();
    for (VariablePolicy policy : policies) {
      Map<String, Map<String, Source>> forms = new LinkedHashMap<>();
      policy
          .completedBy()
          .forEach(
              (form, variables) -> {
                Map<String, Source> map = new LinkedHashMap<>();
                variables.forEach((variable, attribute) -> map.put(variable, Source.of(attribute)));
                forms.put(form, Collections.unmodifiableMap(map));
              });
      if (!forms.isEmpty()) {
        bindings.put(policy.processDefinitionKey(), Collections.unmodifiableMap(forms));
      }
    }
    return Collections.unmodifiableMap(bindings);
  }

  /** {@code null} when the service has none. */
  public static Map<String, Source> bindingsFor(String processDefinitionKey) {
    return Holder.BINDINGS.get(processDefinitionKey);
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }
}
