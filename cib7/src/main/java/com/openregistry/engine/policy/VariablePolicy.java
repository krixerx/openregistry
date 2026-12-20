package com.openregistry.engine.policy;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The top-level process variables a client may write for one process definition: once when it
 * starts the process, and once per user-task form. Loaded from {@code
 * processes/<service>/variable-policy.json}, which the service builder generates from the spec.
 *
 * @param processDefinitionKey the BPMN process id the policy applies to
 * @param start variables a start request may carry
 * @param forms form id (the key of the task's {@code camunda:formRef}) to the variables a
 *     completion of that form may carry
 * @param identity variable to the account attribute it holds ({@code givenName}, {@code
 *     familyName}, {@code fullName}, {@code email}): set from the signed-in user at start and
 *     checked on every completion, so the applicant cannot change it (identity package)
 * @param completedBy form id to (variable to {@link #COMPLETED_BY_SOURCES attribute}): set from the
 *     signed-in user who completes a task of that form (platform API 3.2). Never client writable:
 *     the registry refuses a policy that lists such a variable anywhere, so the filter answers 403
 *     to a client that sends one.
 * @param caseNumber how the engine numbers this process's cases (platform API 3.2), or {@code null}
 *     for none: at start the engine takes the next value of the process's counter and sets it as
 *     the business key and as the variable {@link #CASE_NUMBER_VARIABLE}. A client may then send no
 *     business key at start.
 * @param record the entity of the service's case record in the domain registry ({@code
 *     business-applications}), or {@code null}: the case's application lives there, keyed by the
 *     process instance id, and the {@code records} bean and the documents read it
 */
public record VariablePolicy(
    String processDefinitionKey,
    Set<String> start,
    Map<String, Set<String>> forms,
    Map<String, String> identity,
    Map<String, Map<String, String>> completedBy,
    CaseNumber caseNumber,
    String record) {

  /** The variable the engine sets to the minted case number; never client writable. */
  public static final String CASE_NUMBER_VARIABLE = "caseNumber";

  /**
   * The optional {@code caseNumber} section: a case number is {@code prefix} followed by the
   * counter value left-padded with zeros to {@code width} digits ({@code ER000042}). A counter that
   * outgrows the width keeps all its digits.
   */
  public record CaseNumber(String prefix, int width) {

    /** The case number for one counter value. */
    public String format(long value) {
      String digits = Long.toString(value);
      return prefix + "0".repeat(Math.max(0, width - digits.length())) + digits;
    }
  }

  /** The account attributes an identity variable may hold. */
  public static final Set<String> IDENTITY_SOURCES =
      Set.of("givenName", "familyName", "fullName", "email");

  /** The account attributes a {@code completedBy} variable may hold. */
  public static final Set<String> COMPLETED_BY_SOURCES = Set.of("fullName", "email", "userId");

  public VariablePolicy {
    start = Set.copyOf(start);
    forms = Map.copyOf(forms);
    identity = Map.copyOf(identity);
    Map<String, Map<String, String>> copy = new java.util.LinkedHashMap<>();
    completedBy.forEach((form, variables) -> copy.put(form, Map.copyOf(variables)));
    completedBy = Map.copyOf(copy);
  }

  /** A policy without a case record. */
  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity,
      Map<String, Map<String, String>> completedBy,
      CaseNumber caseNumber) {
    this(processDefinitionKey, start, forms, identity, completedBy, caseNumber, null);
  }

  /** A policy without a case number. */
  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity,
      Map<String, Map<String, String>> completedBy) {
    this(processDefinitionKey, start, forms, identity, completedBy, null);
  }

  /** A policy without {@code completedBy} variables. */
  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity) {
    this(processDefinitionKey, start, forms, identity, Map.of());
  }

  /** A policy without identity variables. */
  public VariablePolicy(
      String processDefinitionKey, Set<String> start, Map<String, Set<String>> forms) {
    this(processDefinitionKey, start, forms, Map.of());
  }

  /** The allowlist for a task's form ref key, or empty if there is none or no entry for it. */
  public Optional<Set<String>> form(String formId) {
    if (formId == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(forms.get(formId));
  }
}
