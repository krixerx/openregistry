package com.openregistry.backend.notifications;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The event stream that tells a signed-in person which of their cases changed. It carries only the
 * case's id; what happened is read from the other endpoints.
 */
@RestController
public class ChangeStreamController {

  private static final Logger log = LoggerFactory.getLogger(ChangeStreamController.class);

  private final ChangeStreams streams;
  private final CaseAccessService caseAccess;

  public ChangeStreamController(ChangeStreams streams, CaseAccessService caseAccess) {
    this.streams = streams;
    this.caseAccess = caseAccess;
  }

  @GetMapping("/api/notifications/stream")
  public SseEmitter stream(HttpServletResponse response) {
    String me = caseAccess.callerUsername();
    if (me == null) {
      throw new AccessDeniedException("The token names no user.");
    }
    SseEmitter emitter = streams.open(me);
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    // nginx buffers a proxied response unless the response itself says not to.
    response.setHeader("X-Accel-Buffering", "no");
    return emitter;
  }

  /** Both refusals set their content type, because the caller accepts only an event stream. */
  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<ApiError> nameless() {
    log.warn("Refused a change stream: the token names no user");
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .contentType(MediaType.APPLICATION_JSON)
        .body(ApiError.forStatus(HttpStatus.FORBIDDEN));
  }

  @ExceptionHandler(ChangeStreams.FullException.class)
  ResponseEntity<ApiError> full() {
    log.warn("Refused a change stream: the limit of open streams is reached");
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .contentType(MediaType.APPLICATION_JSON)
        .body(new ApiError("too_many_streams", "Too many open streams. Try again later."));
  }
}
