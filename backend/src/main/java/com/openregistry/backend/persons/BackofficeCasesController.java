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
 * A civil servant starts a service for a person, who becomes the case owner. The person is read
 * from the registry again, never taken from the browser.
 */
@RestController
@RequestMapping("/api/backoffice/cases")
public class BackofficeCasesController {

  private static final Logger log = LoggerFactory.getLogger(BackofficeCasesController.class);

  private static final Set<String> PHONE_KINDS = Set.of("mobile", "phone");

  private final PersonDirectory personDirectory;
  private final AccountLinks accountLinks;
  private final ServicesController servicesController;
  private final EngineClient engineClient;
  private final CaseAccessService caseAccessService;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public BackofficeCasesController(
      PersonDirectory personDirectory,
      AccountLinks accountLinks,
      ServicesController servicesController,
      EngineClient engineClient,
      CaseAccessService caseAccessService) {
    this.personDirectory = personDirectory;
    this.accountLinks = accountLinks;
    this.servicesController = servicesController;
    this.engineClient = engineClient;
    this.caseAccessService = caseAccessService;
  }

  /** Other fields, contacts included, are ignored. */
  public record StartRequest(String serviceKey, String personalCode) {}

  public record Started(String processInstanceId, String owner) {}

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
        || servicesController.services().stream().noneMatch(s -> s.key().equals(serviceKey))) {
      return ResponseEntity.badRequest()
          .body(new ApiError("unknown_service", "No startable service has this key."));
    }
    String operator = caseAccessService.callerUsername();
    if (operator == null) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(ApiError.forStatus(HttpStatus.FORBIDDEN));
    }
    Person person = personDirectory.find(code).orElse(null);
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

    String owner = accountLinks.usernameOf(code).orElse("person:" + person.id());
    Map<String, String> strings = new LinkedHashMap<>();
    strings.put("onBehalfOf", owner);
    strings.put("assistedBy", operator);
    strings.put("applicantCode", code);
    String id =
        engineClient.startProcess(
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
    return objectMapper.valueToTree(snapshot);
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
