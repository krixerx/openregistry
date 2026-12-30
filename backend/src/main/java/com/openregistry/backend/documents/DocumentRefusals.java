package com.openregistry.backend.documents;

import com.openregistry.backend.documents.DocumentsController.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Passes the document service's refusal on, before the catch-all would make it a 500. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DocumentRefusals {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentRefusals.class);

  @ExceptionHandler
  ResponseEntity<ErrorResponse> refused(DocumentRefusedException e) {
    LOG.warn("The document service refused the request: {}", e.getMessage());
    return ResponseEntity.badRequest().body(new ErrorResponse("bad_request", e.getMessage()));
  }
}
