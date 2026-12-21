package com.openregistry.backend.forms;

import com.openregistry.backend.docs.ApiShapes;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.forms.FormGateway.Answer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "Tasks and forms")
public class FormsController {

  private static final Logger log = LoggerFactory.getLogger(FormsController.class);

  private final FormGateway gateway;

  public FormsController(FormGateway gateway) {
    this.gateway = gateway;
  }

  @GetMapping("/tasks/{taskId}")
  @Operation(
      summary = "Read the values a task's form renders with",
      description =
          "The task's variables and the case record fields its form reads, with the saved draft"
              + " where there is one. Only for a task the caller may see.")
  @ApiResponse(
      responseCode = "200",
      description = "The form's values.",
      content = @Content(schema = @Schema(implementation = ApiShapes.TaskFormValues.class)))
  @ApiResponse(responseCode = "404", description = "No such task, or not the caller's.")
  @ApiResponse(
      responseCode = "502",
      description = "The engine could not be reached (engine_failed).")
  @ApiResponse(
      responseCode = "503",
      description = "The case record could not be read (registry_unavailable).")
  public ResponseEntity<?> taskValues(@PathVariable String taskId) {
    return answer(gateway.taskValues(taskId));
  }

  @PutMapping("/tasks/{taskId}/draft")
  @Operation(
      summary = "Save a task's form as a draft",
      description =
          "Keeps what the form holds so far without submitting it; nothing reaches the process."
              + " Only the task's assignee or a candidate may save. On a form with case record"
              + " fields, values are checked as on submit, except that required ones may be"
              + " missing.")
  @ApiResponse(responseCode = "204", description = "The draft was saved.")
  @ApiResponse(
      responseCode = "400",
      description = "A value is invalid (invalid_values) or the engine rejected it.")
  @ApiResponse(
      responseCode = "403",
      description = "A field is not on this form (not_writable), or the engine refused.")
  @ApiResponse(responseCode = "404", description = "No such task, or not the caller's to write.")
  @ApiResponse(
      responseCode = "409",
      description = "The case record is no longer a draft (submission_closed, registry_conflict).")
  @ApiResponse(responseCode = "502", description = "The engine failed (engine_failed).")
  @ApiResponse(
      responseCode = "503",
      description = "The case record could not be saved (registry_unavailable).")
  public ResponseEntity<?> saveDraft(
      @PathVariable String taskId,
      @io.swagger.v3.oas.annotations.parameters.RequestBody(
              content = @Content(schema = @Schema(implementation = ApiShapes.FormSubmission.class)))
          @RequestBody(required = false)
          JsonNode body) {
    return answer(gateway.saveDraft(taskId, body));
  }

  @PostMapping("/tasks/{taskId}")
  @Operation(
      summary = "Submit a task's form",
      description =
          "Checks the whole form against its schema, saves the case record fields and completes"
              + " the task, claiming it first when it is a group task. Only the task's assignee or"
              + " a candidate may submit. Resending a submission whose answer was lost answers"
              + " 200 already_submitted.")
  @ApiResponse(responseCode = "204", description = "The task was completed.")
  @ApiResponse(
      responseCode = "200",
      description = "The caller had already completed this task with this submission.",
      content = @Content(schema = @Schema(implementation = ApiShapes.AlreadySubmitted.class)))
  @ApiResponse(
      responseCode = "400",
      description =
          "A value is invalid (invalid_values), an identity field differs from the account"
              + " (identity_mismatch), or the engine rejected the completion (engine_rejected).")
  @ApiResponse(
      responseCode = "403",
      description = "A field is not on this form (not_writable), or the engine refused.")
  @ApiResponse(responseCode = "404", description = "No such task, or not the caller's to submit.")
  @ApiResponse(
      responseCode = "409",
      description =
          "The task is not open (submission_pending), the form was already processed"
              + " (submission_closed), or the case record is in another state"
              + " (registry_conflict).")
  @ApiResponse(responseCode = "502", description = "The engine failed (engine_failed).")
  @ApiResponse(
      responseCode = "503",
      description = "The case record could not be saved (registry_unavailable).")
  public ResponseEntity<?> submit(
      @PathVariable String taskId,
      @io.swagger.v3.oas.annotations.parameters.RequestBody(
              content = @Content(schema = @Schema(implementation = ApiShapes.FormSubmission.class)))
          @RequestBody(required = false)
          JsonNode body) {
    return answer(gateway.submit(taskId, body));
  }

  @PostMapping("/processes/{processKey}/start")
  @Operation(
      summary = "Start a service",
      description =
          "Opens a case of the service named by its key (GET /api/public/services) as the caller."
              + " Only the service's start fields may be sent; usually none. Accept-Language picks"
              + " the case's language.")
  @ApiResponse(
      responseCode = "200",
      description = "The case was opened.",
      content = @Content(schema = @Schema(implementation = ApiShapes.StartedCase.class)))
  @ApiResponse(
      responseCode = "400",
      description =
          "A value is invalid (invalid_values) or the engine rejected it (engine_rejected).")
  @ApiResponse(
      responseCode = "403",
      description = "A field cannot be set when starting (not_writable), or the engine refused.")
  @ApiResponse(responseCode = "404", description = "No such service.")
  @ApiResponse(responseCode = "502", description = "The engine failed (engine_failed).")
  public ResponseEntity<?> start(
      @PathVariable String processKey,
      @io.swagger.v3.oas.annotations.parameters.RequestBody(
              content = @Content(schema = @Schema(implementation = ApiShapes.FormSubmission.class)))
          @RequestBody(required = false)
          JsonNode body,
      @Parameter(description = "The case's language, such as en or es.")
          @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, required = false)
          String acceptLanguage) {
    return answer(gateway.start(processKey, body, acceptLanguage));
  }

  @GetMapping("/cases/{caseId}")
  @Operation(
      summary = "Read a case's values",
      description =
          "The read-only values of one of the caller's cases, for showing a submitted form. Name"
              + " the form to include the case record fields it reads.")
  @ApiResponse(
      responseCode = "200",
      description = "The case's values.",
      content = @Content(schema = @Schema(implementation = ApiShapes.CaseFormValues.class)))
  @ApiResponse(responseCode = "404", description = "No such case, or not the caller's.")
  @ApiResponse(
      responseCode = "503",
      description = "The case record could not be read (registry_unavailable).")
  public ResponseEntity<?> caseValues(
      @Parameter(description = "The case's process instance id.") @PathVariable String caseId,
      @Parameter(description = "A form id, such as one a task's camundaFormRef.key names.")
          @RequestParam(value = "form", required = false)
          String form) {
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
