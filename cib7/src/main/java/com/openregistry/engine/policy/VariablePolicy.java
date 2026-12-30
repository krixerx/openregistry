package com.openregistry.engine.policy;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a client may write in one process, at start and per form, and what the engine sets itself,
 * as {@code variable-policy.json} declares it (docs/service-files.md).
 */
public record VariablePolicy(
    String processDefinitionKey,
    Set<String> start,
    Map<String, Set<String>> forms,
    Map<String, String> identity,
    Map<String, Map<String, String>> completedBy,
    CaseNumber caseNumber,
    String record) {

  public static final String CASE_NUMBER_VARIABLE = "caseNumber";

  /** Set by the step that files the certificate; the backend tells the applicant of it. */
  public static final String CERTIFICATE_DOCUMENT_VARIABLE = "certificateDocumentId";

  /**
   * The prefix and the counter padded with zeros to {@code width} digits; a longer counter keeps
   * all its digits.
   */
  public record CaseNumber(String prefix, int width) {

    public String format(long value) {
      String digits = Long.toString(value);
      return prefix + "0".repeat(Math.max(0, width - digits.length())) + digits;
    }
  }

  public static final Set<String> IDENTITY_SOURCES =
      Set.of("givenName", "familyName", "fullName", "email");

  public static final Set<String> COMPLETED_BY_SOURCES = Set.of("fullName", "email", "userId");

  public VariablePolicy {
    start = Set.copyOf(start);
    forms = Map.copyOf(forms);
    identity = Map.copyOf(identity);
    Map<String, Map<String, String>> copy = new java.util.LinkedHashMap<>();
    completedBy.forEach((form, variables) -> copy.put(form, Map.copyOf(variables)));
    completedBy = Map.copyOf(copy);
  }

  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity,
      Map<String, Map<String, String>> completedBy,
      CaseNumber caseNumber) {
    this(processDefinitionKey, start, forms, identity, completedBy, caseNumber, null);
  }

  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity,
      Map<String, Map<String, String>> completedBy) {
    this(processDefinitionKey, start, forms, identity, completedBy, null);
  }

  public VariablePolicy(
      String processDefinitionKey,
      Set<String> start,
      Map<String, Set<String>> forms,
      Map<String, String> identity) {
    this(processDefinitionKey, start, forms, identity, Map.of());
  }

  public VariablePolicy(
      String processDefinitionKey, Set<String> start, Map<String, Set<String>> forms) {
    this(processDefinitionKey, start, forms, Map.of());
  }

  public Optional<Set<String>> form(String formId) {
    if (formId == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(forms.get(formId));
  }
}
