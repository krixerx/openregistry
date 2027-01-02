package com.openregistry.backend.persons;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Civil servants find, create and correct persons. A personal code travels in the body, so it stays
 * out of the access logs.
 */
@RestController
@RequestMapping("/api/backoffice/persons")
public class BackofficePersonsController {

  static final Pattern PERSONAL_CODE = Pattern.compile("[A-Z0-9]{11}");

  private final PersonDirectory personDirectory;
  private final CaseAccessService caseAccessService;

  public BackofficePersonsController(
      PersonDirectory personDirectory, CaseAccessService caseAccessService) {
    this.personDirectory = personDirectory;
    this.caseAccessService = caseAccessService;
  }

  /** {@code personalCode} is read only on search and create. */
  public record PersonRequest(
      String personalCode, String givenName, String familyName, List<Person.Contact> contacts) {}

  @PostMapping("/search")
  public ResponseEntity<?> search(@RequestBody PersonRequest request) {
    String code = normalized(request.personalCode());
    if (code == null) {
      return refused(HttpStatus.BAD_REQUEST, "invalid_personal_code");
    }
    return personDirectory
        .find(code)
        .<ResponseEntity<?>>map(ResponseEntity::ok)
        .orElseGet(() -> refused(HttpStatus.NOT_FOUND, "person_not_found"));
  }

  @PostMapping
  public ResponseEntity<?> create(@RequestBody PersonRequest request) {
    String code = normalized(request.personalCode());
    if (code == null) {
      return refused(HttpStatus.BAD_REQUEST, "invalid_personal_code");
    }
    if (request.contacts() == null) {
      return refused(HttpStatus.BAD_REQUEST, "invalid_contacts");
    }
    String me = caseAccessService.callerUsername();
    if (me == null) {
      return refused(HttpStatus.FORBIDDEN, null);
    }
    Person created =
        personDirectory.create(
            code, request.givenName(), request.familyName(), request.contacts(), me);
    return ResponseEntity.status(HttpStatus.CREATED).body(created);
  }

  /** Replaces every contact, so a request without {@code contacts} is refused. */
  @PutMapping("/{id}")
  public ResponseEntity<?> update(@PathVariable String id, @RequestBody PersonRequest request) {
    if (!isUuid(id)) {
      return refused(HttpStatus.NOT_FOUND, "person_not_found");
    }
    if (request.contacts() == null) {
      return refused(HttpStatus.BAD_REQUEST, "invalid_contacts");
    }
    String me = caseAccessService.callerUsername();
    if (me == null) {
      return refused(HttpStatus.FORBIDDEN, null);
    }
    return ResponseEntity.ok(
        personDirectory.update(
            id, request.givenName(), request.familyName(), request.contacts(), me));
  }

  @ExceptionHandler(PersonDirectoryException.class)
  ResponseEntity<ApiError> directoryRefused(PersonDirectoryException e) {
    return ResponseEntity.status(e.status()).body(new ApiError(e.code(), e.text()));
  }

  /** Null when malformed. */
  static String normalized(String personalCode) {
    if (personalCode == null) {
      return null;
    }
    String code = personalCode.strip().toUpperCase(Locale.ROOT);
    return PERSONAL_CODE.matcher(code).matches() ? code : null;
  }

  private static boolean isUuid(String id) {
    try {
      return UUID.fromString(id).toString().equals(id.toLowerCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static ResponseEntity<?> refused(HttpStatus status, String code) {
    ApiError error =
        code == null
            ? ApiError.forStatus(status)
            : new ApiError(code, PersonDirectoryException.MESSAGES.get(code));
    return ResponseEntity.status(status).body(error);
  }
}
