package com.openregistry.backend.persons;

import com.openregistry.backend.accounts.AccountLinks;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import com.openregistry.backend.services.ServicesController;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The assisted start: a civil servant starts a service for a person, who stays the case owner. The
 * person is read again from the registry, so no name or contact from the browser reaches the case,
 * and the start runs as the service account with the system-owned owner variables.
 */
@RestController
@RequestMapping("/api/backoffice/cases")
public class BackofficeCasesController {

  private static final Logger log = LoggerFactory.getLogger(BackofficeCasesController.class);

  private static final Set<String> PHONE_KINDS = Set.of("mobile", "phone");

  private final PersonDirectory persons;
  private final AccountLinks links;
  private final ServicesController services;
  private final EngineClient engine;
  private final CaseAccessService caseAccess;
  private final ObjectMapper json = new ObjectMapper();

  public BackofficeCasesController(
      PersonDirectory persons,
      AccountLinks links,
      ServicesController services,
      EngineClient engine,
      CaseAccessService caseAccess) {
    this.persons = persons;
    this.links = links;
    this.services = services;
    this.engine = engine;
    this.caseAccess = caseAccess;
  }

  /** Any other field of the body, contacts included, is ignored. */
  public record StartRequest(String serviceKey, String personalCode) {}

  public record Started(String processInstanceId, String owner) {}

  /** A refusal naming the contacts the person lacks. */
  public record MissingContacts(String code, String message, List<String> missing) {}

  @PostMapping
  public ResponseEntity<?> start(
      @RequestBody StartRequest request,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
    String code = BackofficePersonsController.normalized(request.personalCode());
    if (code == null) {
      return refused(HttpStatus.BAD_REQUEST, "invalid_personal_code");
    }
    String serviceKey = request.serviceKey();
    if (serviceKey == null
        || services.services().stream().noneMatch(s -> s.key().equals(serviceKey))) {
      return ResponseEntity.badRequest()
          .body(new ApiError("unknown_service", "No startable service has this key."));
    }
    String operator = caseAccess.callerUsername();
    if (operator == null) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(ApiError.forStatus(HttpStatus.FORBIDDEN));
    }
    Person person = persons.find(code).orElse(null);
    if (person == null) {
      return refused(HttpStatus.NOT_FOUND, "person_not_found");
    }
    List<String> missing = new ArrayList<>();
    if (!hasPrimary(person, Set.of("email"))) {
      missing.add("email");
    }
    if (!hasPrimary(person, PHONE_KINDS)) {
      missing.add("phone");
    }
    if (!missing.isEmpty()) {
      return ResponseEntity.badRequest()
          .body(
              new MissingContacts(
                  "missing_contacts",
                  "The person has no primary " + String.join(" or ", missing) + ".",
                  missing));
    }

    String owner = links.usernameOf(code).orElse("person:" + person.id());
    Map<String, String> strings = new LinkedHashMap<>();
    strings.put("onBehalfOf", owner);
    strings.put("assistedBy", operator);
    strings.put("applicantCode", code);
    String id =
        engine.startProcess(
            serviceKey, strings, Map.of("personSnapshot", snapshot(person)), acceptLanguage);
    log.info("Civil servant {} started case {} of {} for its owner", operator, id, serviceKey);
    return ResponseEntity.status(HttpStatus.CREATED).body(new Started(id, owner));
  }

  @ExceptionHandler(PersonDirectoryException.class)
  ResponseEntity<ApiError> directoryRefused(PersonDirectoryException e) {
    return ResponseEntity.status(e.status()).body(new ApiError(e.code(), e.text()));
  }

  private JsonNode snapshot(Person person) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("personId", person.id());
    snapshot.put("givenName", person.givenName());
    snapshot.put("familyName", person.familyName());
    snapshot.put("contacts", person.contacts());
    return json.valueToTree(snapshot);
  }

  private static boolean hasPrimary(Person person, Set<String> kinds) {
    return person.contacts().stream()
        .anyMatch(
            c ->
                kinds.contains(c.kind())
                    && Boolean.TRUE.equals(c.primary())
                    && !Objects.toString(c.value(), "").isBlank());
  }

  private static ResponseEntity<?> refused(HttpStatus status, String code) {
    return ResponseEntity.status(status)
        .body(new ApiError(code, PersonDirectoryException.MESSAGES.get(code)));
  }
}
