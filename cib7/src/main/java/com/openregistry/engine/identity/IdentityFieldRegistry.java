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
 * Which process variables of each service are "trusted identity" fields: values derived from the
 * signed-in user's Keycloak profile instead of typed by the applicant.
 *
 * <p>The service pack declares them per process in the {@code identity} section of its {@code
 * variable-policy.json} (variable to {@code givenName}, {@code familyName}, {@code fullName} or
 * {@code email}), generated from the spec's variable write policy; field names differ per service.
 * Read once from the classpath, like the policies themselves.
 *
 * <p>Both halves of the feature read this map:
 *
 * <ul>
 *   <li>{@link IdentityPopulationListener} writes these variables at process start.
 *   <li>{@link IdentityValidationListener} re-derives them on completion of the applicant task and
 *       rejects any tampered value.
 * </ul>
 *
 * <p>Only attributes Keycloak actually holds can be sources (given/family name, the two joined,
 * email, and for {@code completedBy} the user id).
 */
public final class IdentityFieldRegistry {

  /** Which Keycloak profile attribute a process variable is sourced from / validated against. */
  public enum Source {
    GIVEN_NAME,
    FAMILY_NAME,
    /** Given and family name joined by one space; either alone when the other is empty. */
    FULL_NAME,
    EMAIL,
    /** The login name the engine knows the user by; only for {@code completedBy}. */
    USER_ID;

    /**
     * The source for a policy's attribute name ({@link VariablePolicy#IDENTITY_SOURCES}, {@link
     * VariablePolicy#COMPLETED_BY_SOURCES}).
     */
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

    /** The trusted value for this source from a Keycloak user; never null, always trimmed. */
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

    /** Email comparison is case-insensitive; names are exact after trimming. */
    public boolean matches(String trusted, String submitted) {
      String actual = submitted == null ? "" : submitted.trim();
      return this == EMAIL ? trusted.equalsIgnoreCase(actual) : trusted.equals(actual);
    }
  }

  /** Loaded on first use: the listeners are not Spring beans; the policies are on the classpath. */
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

  /** Identity bindings per process definition key, from the policies' identity sections. */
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

  /**
   * The {@code completedBy} bindings of the policies: process definition key to form id to
   * (variable to source). Read per engine from its {@link
   * com.openregistry.engine.policy.VariablePolicyRegistry}, at parse time.
   */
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

  /** Bindings for a process definition key, or {@code null} if the service has none. */
  public static Map<String, Source> bindingsFor(String processDefinitionKey) {
    return Holder.BINDINGS.get(processDefinitionKey);
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }
}
