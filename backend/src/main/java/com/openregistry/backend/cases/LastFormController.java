package com.openregistry.backend.cases;

import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.casehistory.CaseHistoryStep;
import com.openregistry.backend.docs.ApiShapes;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Camunda form of a case's last completed user step, from the deployment of the case's own
 * process version, for the read-only case view. The step and the version come from the case history
 * record. Callers who may not see the case and unknown ids get the same 404.
 */
@RestController
@RequestMapping("/api/cases")
@Tag(name = "Cases")
public class LastFormController {

  private static final Logger log = LoggerFactory.getLogger(LastFormController.class);

  private static final Pattern FORM_ID = Pattern.compile("^[a-z][a-z0-9-]{0,62}$");

  private final CaseAccessService caseAccess;
  private final CaseHistoryReader records;
  private final EngineClient engine;

  public LastFormController(
      CaseAccessService caseAccess, CaseHistoryReader records, EngineClient engine) {
    this.caseAccess = caseAccess;
    this.records = records;
    this.engine = engine;
  }

  @GetMapping("/{processInstanceId}/last-form")
  @Operation(
      summary = "Read the form of a case's last completed step",
      description =
          "The Camunda form JSON document of the last user step completed on "
              + "the case, from the case's own service version, for showing what was "
              + "submitted read-only. Its values come from GET "
              + "/api/forms/cases/{caseId}.")
  @ApiResponse(
      responseCode = "200",
      description = "The form document.",
      content = @Content(schema = @Schema(implementation = ApiShapes.CamundaForm.class)))
  @ApiResponse(
      responseCode = "404",
      description = "No such case, not the caller's, or no completed step with a form.")
  public ResponseEntity<?> lastForm(@PathVariable String processInstanceId) {
    if (!caseAccess.canAccessCase(processInstanceId)) {
      log.warn(
          "Refused the last form of case {} to {}: no access or no such case",
          processInstanceId,
          caseAccess.callerUsername());
      return notFound();
    }
    String definitionId =
        records.find(processInstanceId).map(CaseHistory::getProcessDefinitionId).orElse(null);
    CaseHistoryStep step = records.lastCompletedUserStep(processInstanceId).orElse(null);
    if (definitionId == null || step == null) {
      return notFound();
    }
    String formId = step.getFormRef();
    if (formId == null || !FORM_ID.matcher(formId).matches()) {
      log.warn("Case {}: step {} has no usable form ref", processInstanceId, step.getTaskKey());
      return notFound();
    }
    String deploymentId = engine.deploymentIdOf(definitionId);
    byte[] form =
        deploymentId == null ? null : engine.deploymentResource(deploymentId, formId + ".form");
    if (form == null) {
      log.warn(
          "Case {}: no form {} in the deployment of definition {}",
          processInstanceId,
          formId,
          definitionId);
      return notFound();
    }
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(form);
  }

  private static ResponseEntity<ErrorResponse> notFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorResponse("not_found", "No such case."));
  }

  public record ErrorResponse(String code, String message) {}
}
