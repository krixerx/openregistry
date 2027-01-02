package com.openregistry.backend.incidents;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.CaseAccessService;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Lists and retries engine incidents for civil servants with their own Bearer, so the engine's
 * grants decide.
 */
@RestController
@RequestMapping("/api/backoffice/incidents")
public class IncidentsController {

  private static final Logger log = LoggerFactory.getLogger(IncidentsController.class);

  private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9:._-]{0,63}$");

  private final CallerEngine callerEngine;
  private final CaseAccessService caseAccessService;

  public IncidentsController(CallerEngine callerEngine, CaseAccessService caseAccessService) {
    this.callerEngine = callerEngine;
    this.caseAccessService = caseAccessService;
  }

  /** {@code retryable} is true for a failed job. The id of the job is never sent. */
  public record Incident(
      String id,
      String processDefinitionId,
      String processInstanceId,
      String incidentTimestamp,
      String incidentType,
      String activityId,
      String incidentMessage,
      boolean retryable) {

    static Incident of(JsonNode incident) {
      return new Incident(
          text(incident, "id"),
          text(incident, "processDefinitionId"),
          text(incident, "processInstanceId"),
          text(incident, "incidentTimestamp"),
          text(incident, "incidentType"),
          text(incident, "activityId"),
          text(incident, "incidentMessage"),
          jobId(incident) != null);
    }
  }

  @GetMapping
  public List<Incident> incidents() {
    List<Incident> incidents = new ArrayList<>();
    for (JsonNode incident : callerEngine.incidents(bearer())) {
      incidents.add(Incident.of(incident));
    }
    return incidents;
  }

  /** One more attempt; the incident ends if it works. */
  @PostMapping("/{incidentId}/retry")
  public ResponseEntity<ApiError> retry(@PathVariable String incidentId) {
    String me = caseAccessService.callerUsername();
    if (!ID.matcher(incidentId).matches()) {
      return answer(HttpStatus.NOT_FOUND, null);
    }
    JsonNode incident = callerEngine.incident(bearer(), incidentId).orElse(null);
    if (incident == null) {
      log.warn(
          "Refused to retry incident {} for {}: no such incident or not visible", incidentId, me);
      return answer(HttpStatus.NOT_FOUND, null);
    }
    String jobId = jobId(incident);
    if (jobId == null) {
      return answer(
          HttpStatus.CONFLICT,
          new ApiError("not_retryable", "Only an incident of a failed job can be retried."));
    }
    callerEngine.setJobRetries(bearer(), jobId, 1);
    log.info("Incident {} retried by {}", incidentId, me);
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler(EngineException.class)
  public ResponseEntity<ApiError> engineFailed(EngineException e) {
    if (e.status() == 403 || e.status() == 404) {
      log.warn(
          "Refused an incident call to {}: the engine answered {}",
          caseAccessService.callerUsername(),
          e.status());
      return answer(HttpStatus.NOT_FOUND, null);
    }
    log.warn("Engine call for incidents failed with {}", e.status());
    return answer(
        HttpStatus.BAD_GATEWAY, new ApiError("engine_failed", "The engine could not be reached."));
  }

  private static String jobId(JsonNode incident) {
    String configuration = text(incident, "configuration");
    return "failedJob".equals(text(incident, "incidentType"))
            && configuration != null
            && ID.matcher(configuration).matches()
        ? configuration
        : null;
  }

  private static ResponseEntity<ApiError> answer(HttpStatus status, ApiError error) {
    return ResponseEntity.status(status).body(error == null ? ApiError.forStatus(status) : error);
  }

  private static String text(JsonNode node, String field) {
    return node.path(field).isString() ? node.path(field).asString() : null;
  }

  private static String bearer() {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken j) {
      return j.getToken().getTokenValue();
    }
    throw new IllegalStateException("/api/backoffice is served only to a JWT caller");
  }
}
