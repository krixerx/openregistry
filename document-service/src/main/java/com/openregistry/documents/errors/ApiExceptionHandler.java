package com.openregistry.documents.errors;

import java.util.Locale;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import software.amazon.awssdk.core.exception.SdkException;

/** Answers every error with Problem Details, and never with or about a value from the request. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler
  ProblemDetail refusal(Refusal refusal, WebRequest request) {
    if (refusal.status() == HttpStatus.NOT_FOUND) {
      LOG.debug("Not found {}", request.getDescription(false));
    } else {
      LOG.warn("Refused {}: {}", request.getDescription(false), refusal.getMessage());
    }
    return Problems.of(refusal.status(), refusal.code(), refusal.getMessage());
  }

  @ExceptionHandler
  ProblemDetail storage(SdkException e, WebRequest request) {
    LOG.error("Storage failed for {}", request.getDescription(false), e);
    return Problems.of(
        HttpStatus.SERVICE_UNAVAILABLE, "storage_unavailable", "Storage did not answer.");
  }

  @ExceptionHandler
  ProblemDetail unexpected(Exception e, WebRequest request) {
    LOG.error("Request {} failed", request.getDescription(false), e);
    return Problems.of(
        HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "Something went wrong on the server.");
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    String detail =
        e instanceof MethodArgumentNotValidException invalid
            ? "Missing or invalid: "
                + invalid.getFieldErrors().stream()
                    .map(FieldError::getField)
                    .distinct()
                    .sorted()
                    .collect(Collectors.joining(", "))
                + "."
            : "The request was not accepted.";
    LOG.warn(
        "Refused {} with {}: {} {}",
        request.getDescription(false),
        status.value(),
        e.getClass().getSimpleName(),
        detail);
    HttpStatus known = HttpStatus.resolve(status.value());
    String code = known == null ? "http_" + status.value() : known.name().toLowerCase(Locale.ROOT);
    return new ResponseEntity<>(Problems.of(status, code, detail), headers, status);
  }
}
