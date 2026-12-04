package com.openregistry.backend.errors;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Answers the refusals Spring MVC raises before or instead of a controller (unreadable body,
 * missing or mistyped parameter, wrong method or content type, unmatched path, a bare {@code
 * ResponseStatusException}) and any unexpected failure with {@link ApiError}, instead of the
 * framework's default body. The exception text never reaches the caller, and the log names the
 * route, never the path, because public paths carry capability tokens.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  private static final String PUBLIC = "/api/public/";

  private static final Pattern AREA = Pattern.compile("[a-z]+(-[a-z]+)*");

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> unexpected(Exception ex, WebRequest request) {
    log.error("Request {} failed", route(request), ex);
    return envelope(HttpStatus.INTERNAL_SERVER_ERROR, new HttpHeaders());
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex,
      Object body,
      HttpHeaders headers,
      HttpStatusCode statusCode,
      WebRequest request) {
    if (statusCode.is5xxServerError()) {
      log.error("Request {} failed", route(request), ex);
    } else if (statusCode.value() == HttpStatus.NOT_FOUND.value()) {
      // Unmatched paths and registry misses, often anonymous: per-request WARN would be a log
      // flood.
      log.debug("Not found {}", route(request));
    } else {
      log.warn(
          "Refused {} with {}: {}",
          route(request),
          statusCode.value(),
          ex.getClass().getSimpleName());
    }
    return envelope(statusCode, headers);
  }

  /**
   * The method and the matched route pattern; without a controller match, the path with every
   * segment after {@code /api/public/<area>} masked, and the area too unless it is a plain word.
   */
  static String route(WebRequest request) {
    if (!(request instanceof ServletWebRequest servlet)) {
      return "(unknown)";
    }
    HttpServletRequest http = servlet.getRequest();
    Object pattern = http.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    String path =
        pattern != null && !pattern.toString().endsWith("/**")
            ? pattern.toString()
            : masked(http.getRequestURI());
    return http.getMethod() + " " + path;
  }

  static String masked(String path) {
    if (path == null || !path.startsWith(PUBLIC)) {
      return path;
    }
    String[] segments = path.substring(PUBLIC.length()).split("/", -1);
    StringBuilder out =
        new StringBuilder(PUBLIC).append(AREA.matcher(segments[0]).matches() ? segments[0] : "*");
    for (int i = 1; i < segments.length; i++) {
      out.append(segments[i].isEmpty() ? "/" : "/*");
    }
    return out.toString();
  }

  private static ResponseEntity<Object> envelope(HttpStatusCode status, HttpHeaders headers) {
    return ResponseEntity.status(status).headers(headers).body(ApiError.forStatus(status));
  }
}
