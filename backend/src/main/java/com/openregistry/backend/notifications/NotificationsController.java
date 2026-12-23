package com.openregistry.backend.notifications;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.notifications.Notifications.NotificationPage;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in person's notifications: whatever their roles, only those of their own cases. */
@RestController
@RequestMapping("/api/notifications")
@Tag(name = "Notifications")
public class NotificationsController {

  private static final Logger log = LoggerFactory.getLogger(NotificationsController.class);

  static final int MAX_IDS = 200;

  private final Notifications notifications;
  private final CaseAccessService caseAccess;

  public NotificationsController(Notifications notifications, CaseAccessService caseAccess) {
    this.notifications = notifications;
    this.caseAccess = caseAccess;
  }

  /** The notifications the caller has seen. */
  public record Seen(
      @Schema(
              description = "1 to 200 notification ids.",
              requiredMode = Schema.RequiredMode.REQUIRED)
          List<UUID> ids) {}

  public record Unread(
      @Schema(description = "The caller's unread notifications, over all cases.") long unread) {}

  @GetMapping
  @Operation(
      summary = "List the caller's notifications",
      description =
          "What happened on the caller's cases in the last 90 days, newest first, one page at a"
              + " time. total counts what the filters match; unread counts all the unread ones.")
  @ApiResponse(
      responseCode = "200",
      description = "One page of notifications.",
      content = @Content(schema = @Schema(implementation = NotificationPage.class)))
  public ResponseEntity<?> list(
      @Parameter(description = "The page, from 0.") @RequestParam(name = "page", defaultValue = "0")
          int page,
      @Parameter(description = "Notifications per page, at most 200.")
          @RequestParam(name = "size", defaultValue = "20")
          int size,
      @Parameter(description = "Only those of this case.")
          @RequestParam(name = "processInstanceId", required = false)
          String processInstanceId,
      @Parameter(description = "Only the unread ones.")
          @RequestParam(name = "unread", defaultValue = "false")
          boolean unread) {
    String me = caseAccess.callerUsername();
    if (me == null) {
      return nameless();
    }
    return ResponseEntity.ok(notifications.of(me, processInstanceId, unread, page, size));
  }

  @PostMapping("/read")
  @Operation(
      summary = "Mark notifications as read",
      description = "Ids that are unknown or not the caller's are ignored, so both look the same.")
  @ApiResponse(
      responseCode = "200",
      description = "How many are left unread.",
      content = @Content(schema = @Schema(implementation = Unread.class)))
  @ApiResponse(responseCode = "400", description = "Not 1 to 200 ids (code bad_request).")
  public ResponseEntity<?> markRead(@RequestBody Seen seen) {
    String me = caseAccess.callerUsername();
    if (me == null) {
      return nameless();
    }
    List<UUID> ids = seen.ids();
    if (ids == null
        || ids.isEmpty()
        || ids.size() > MAX_IDS
        || ids.stream().anyMatch(Objects::isNull)) {
      log.warn("Refused to mark notifications as read for {}: not 1 to {} ids", me, MAX_IDS);
      return ResponseEntity.badRequest()
          .body(new ApiError("bad_request", "ids must hold 1 to " + MAX_IDS + " ids."));
    }
    return ResponseEntity.ok(new Unread(notifications.markRead(me, ids)));
  }

  private static ResponseEntity<?> nameless() {
    log.warn("Refused a notifications request: the token names no user");
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(ApiError.forStatus(HttpStatus.FORBIDDEN));
  }
}
