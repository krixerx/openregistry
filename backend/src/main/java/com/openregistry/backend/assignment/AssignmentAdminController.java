package com.openregistry.backend.assignment;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The administrator's assignment page: which services assign review tasks automatically, each
 * reviewer's availability, maximum and current pace, and the latest decisions with their reasons.
 * Only the {@code openregistry-admin} role reaches it ({@code SecurityConfig}).
 */
@RestController
@RequestMapping("/api/admin/assignment")
public class AssignmentAdminController {

  private static final Logger log = LoggerFactory.getLogger(AssignmentAdminController.class);

  static final int MAX_OPEN_LIMIT = 500;
  static final int RECENT = 50;

  private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,62}$");

  public record ServiceMode(String key, String name, boolean automatic) {}

  public record ReviewerView(
      String username,
      boolean available,
      int maxOpen,
      int openTasks,
      long completedInWindow,
      boolean configured) {}

  public record Overview(
      String reviewerGroup,
      int windowDays,
      int defaultMaxOpen,
      List<ServiceMode> services,
      List<ReviewerView> reviewers,
      List<AssignmentStore.Decision> recent) {}

  public record ModeChange(Boolean automatic) {}

  public record ReviewerChange(Boolean available, Integer maxOpen) {}

  private final AssignmentStore store;
  private final ReviewerAssignment assignment;
  private final EngineClient engine;
  private final CaseAccessService caseAccess;
  private final Clock clock = Clock.systemUTC();

  public AssignmentAdminController(
      AssignmentStore store,
      ReviewerAssignment assignment,
      EngineClient engine,
      CaseAccessService caseAccess) {
    this.store = store;
    this.assignment = assignment;
    this.engine = engine;
    this.caseAccess = caseAccess;
  }

  @GetMapping
  public Overview overview() {
    Set<String> automatic = store.automaticServices();
    List<ServiceMode> services =
        engine.latestProcessDefinitions().stream()
            .map(
                d ->
                    new ServiceMode(
                        d.path("key").asString(),
                        d.path("name").isString() ? d.path("name").asString() : null,
                        automatic.contains(d.path("key").asString())))
            .sorted(Comparator.comparing(ServiceMode::key))
            .toList();
    var settings = store.reviewerSettings();
    List<ReviewerView> reviewers =
        assignment.reviewers().stream()
            .map(
                r ->
                    new ReviewerView(
                        r.username(),
                        r.available(),
                        r.maxOpen(),
                        r.open(),
                        r.completed(),
                        settings.containsKey(r.username())))
            .sorted(Comparator.comparing(ReviewerView::username))
            .toList();
    return new Overview(
        assignment.reviewerGroup(),
        assignment.windowDays(),
        assignment.defaultMaxOpen(),
        services,
        reviewers,
        store.recent(RECENT));
  }

  @PutMapping("/services/{key}")
  public ResponseEntity<?> setMode(@PathVariable String key, @RequestBody ModeChange change) {
    if (change == null || change.automatic() == null) {
      return bad("invalid_mode", "Send {\"automatic\": true} or {\"automatic\": false}.");
    }
    boolean known =
        engine.latestProcessDefinitions().stream()
            .anyMatch(d -> key.equals(d.path("key").asString()));
    if (!known) {
      log.warn("Refused an assignment mode for unknown service {}", key);
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .body(new ApiError("unknown_service", "No such service."));
    }
    String by = caseAccess.callerUsername();
    store.setAutomatic(key, change.automatic(), by, clock.instant());
    log.info(
        "{} turned automatic assignment {} for {}", by, change.automatic() ? "on" : "off", key);
    return ResponseEntity.noContent().build();
  }

  @PutMapping("/reviewers/{username}")
  public ResponseEntity<?> setReviewer(
      @PathVariable String username, @RequestBody ReviewerChange change) {
    if (!USERNAME.matcher(username).matches()) {
      return bad("invalid_username", "That is not a username.");
    }
    if (change == null
        || change.available() == null
        || change.maxOpen() == null
        || change.maxOpen() < 1
        || change.maxOpen() > MAX_OPEN_LIMIT) {
      return bad(
          "invalid_reviewer",
          "Send available (true or false) and maxOpen from 1 to " + MAX_OPEN_LIMIT + ".");
    }
    String by = caseAccess.callerUsername();
    store.setReviewer(username, change.available(), change.maxOpen(), by, clock.instant());
    log.info(
        "{} set reviewer {} to {}, at most {} open",
        by,
        username,
        change.available() ? "available" : "away",
        change.maxOpen());
    return ResponseEntity.noContent().build();
  }

  private static ResponseEntity<ApiError> bad(String code, String message) {
    log.warn("Refused an assignment setting: {}", code);
    return ResponseEntity.badRequest().body(new ApiError(code, message));
  }
}
