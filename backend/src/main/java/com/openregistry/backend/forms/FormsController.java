package com.openregistry.backend.forms;

import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.forms.FormGateway.Answer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * The SPA's and MCP's one path for every service's forms (JWT class): the values a task's form
 * renders with, its draft, its submit, a case start and a case's read-only values. What each field
 * means comes from the generated descriptors; the work is in {@link FormGateway}.
 */
@RestController
@RequestMapping("/api/forms")
public class FormsController {

  private static final Logger log = LoggerFactory.getLogger(FormsController.class);

  private final FormGateway gateway;

  public FormsController(FormGateway gateway) {
    this.gateway = gateway;
  }

  @GetMapping("/tasks/{taskId}")
  public ResponseEntity<?> taskValues(@PathVariable String taskId) {
    return answer(gateway.taskValues(taskId));
  }

  @PutMapping("/tasks/{taskId}/draft")
  public ResponseEntity<?> saveDraft(
      @PathVariable String taskId, @RequestBody(required = false) JsonNode body) {
    return answer(gateway.saveDraft(taskId, body));
  }

  @PostMapping("/tasks/{taskId}")
  public ResponseEntity<?> submit(
      @PathVariable String taskId, @RequestBody(required = false) JsonNode body) {
    return answer(gateway.submit(taskId, body));
  }

  @PostMapping("/processes/{processKey}/start")
  public ResponseEntity<?> start(
      @PathVariable String processKey,
      @RequestBody(required = false) JsonNode body,
      @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
    return answer(gateway.start(processKey, body, acceptLanguage));
  }

  @GetMapping("/cases/{caseId}")
  public ResponseEntity<?> caseValues(
      @PathVariable String caseId, @RequestParam(value = "form", required = false) String form) {
    return answer(gateway.caseValues(caseId, form));
  }

  /** An engine call that failed anywhere in a gateway method: a lookup, a check or the step. */
  @ExceptionHandler(EngineException.class)
  public ResponseEntity<?> engineFailed(EngineException e) {
    if (e.status() >= 500) {
      log.warn("Engine call from the form gateway failed with {}", e.status());
    }
    return answer(FormGateway.engineFailure(e));
  }

  private static ResponseEntity<?> answer(Answer answer) {
    return answer.body() == null
        ? ResponseEntity.status(answer.status()).build()
        : ResponseEntity.status(answer.status()).body(answer.body());
  }
}
