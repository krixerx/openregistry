package com.openregistry.backend.persons;

import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A person directory call that did not give a person: a refusal the registry worded with one of the
 * published codes, writes switched off for this deployment, or a failure whose detail stays in the
 * log. The code is always one of {@link #MESSAGES}, never text from the remote system.
 */
public class PersonDirectoryException extends RuntimeException {

  static final String UNAVAILABLE = "person_registry_unavailable";
  static final String NOT_SUPPORTED = "not_supported";

  static final Map<String, String> MESSAGES =
      Map.ofEntries(
          Map.entry("person_not_found", "No person has this personal code or id."),
          Map.entry("person_exists", "A person with this personal code already exists."),
          Map.entry("invalid_personal_code", "A personal code is 11 letters or digits."),
          Map.entry("invalid_name", "Given name and family name are required."),
          Map.entry("invalid_contacts", "The contacts must be a list."),
          Map.entry("invalid_contact", "A contact has a missing or unknown field."),
          Map.entry("two_primary_contacts", "Only one contact of each kind can be primary."),
          Map.entry("acting_user_required", "The change has no acting user."),
          Map.entry(NOT_SUPPORTED, "The person registry of this deployment accepts no changes."),
          Map.entry(UNAVAILABLE, "The person registry cannot be reached. Try again later."));

  private final HttpStatus status;
  private final String code;

  PersonDirectoryException(HttpStatus status, String code) {
    super(code);
    this.status = status;
    this.code = code;
  }

  public HttpStatus status() {
    return status;
  }

  public String code() {
    return code;
  }

  public String text() {
    return MESSAGES.get(code);
  }

  static PersonDirectoryException unavailable() {
    return new PersonDirectoryException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
  }

  static PersonDirectoryException notSupported() {
    return new PersonDirectoryException(HttpStatus.NOT_IMPLEMENTED, NOT_SUPPORTED);
  }
}
