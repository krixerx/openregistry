package com.openregistry.backend.cases;

import com.openregistry.backend.casehistory.CaseDrafts;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.FormDescriptors;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Lets an applicant delete a case they never submitted. Applicants may not delete in the engine, so
 * the service account does it after the checks here (docs/security.md rule 6).
 */
@RestController
@RequestMapping("/api/cases")
@Tag(name = "Cases")
public class DraftCaseController {

  private static final Logger log = LoggerFactory.getLogger(DraftCaseController.class);

  private final CaseAccessService caseAccessService;
  private final CaseHistoryReader caseHistoryReader;
  private final CaseDrafts caseDrafts;
  private final EngineClient engineClient;
  private final FormDescriptors formDescriptors;
  private final RegistryClient registryClient;

  public DraftCaseController(
      CaseAccessService caseAccessService,
      CaseHistoryReader caseHistoryReader,
      CaseDrafts caseDrafts,
      EngineClient engineClient,
      FormDescriptors formDescriptors,
      RegistryClient registryClient) {
    this.caseAccessService = caseAccessService;
    this.caseHistoryReader = caseHistoryReader;
    this.caseDrafts = caseDrafts;
    this.engineClient = engineClient;
    this.formDescriptors = formDescriptors;
    this.registryClient = registryClient;
  }

  @GetMapping("/drafts")
  @Operation(
      summary = "List the caller's draft cases",
      description = "The ids of the caller's cases that were opened but never submitted.")
  @ApiResponse(
      responseCode = "200",
      description = "The draft cases' ids.",
      content = @Content(schema = @Schema(implementation = DraftsResponse.class)))
  public ResponseEntity<?> drafts() {
    String me = caseAccessService.callerUsername();
    if (me == null) {
      return ResponseEntity.ok(new DraftsResponse(List.of()));
    }
    return ResponseEntity.ok(new DraftsResponse(caseHistoryReader.draftIdsStartedBy(me)));
  }

  @DeleteMapping("/{processInstanceId}")
  @Operation(
      summary = "Delete a draft case",
      description =
          "Throws away a case the caller opened but never submitted. Only the "
              + "person who started it may delete it.")
  @ApiResponse(responseCode = "204", description = "The case was deleted.")
  @ApiResponse(responseCode = "404", description = "No such draft, or not the caller's.")
  @ApiResponse(
      responseCode = "409",
      description = "The case has been submitted already (not_a_draft).")
  @ApiResponse(
      responseCode = "503",
      description =
          "The case record could not be updated (registry_unavailable), or too many cases are"
              + " being changed (case_busy); try again.")
  public ResponseEntity<?> delete(@PathVariable String processInstanceId) {
    String me = caseAccessService.callerUsername();
    CaseDrafts.Outcome outcome;
    String entity = recordEntity(processInstanceId);
    try {
      outcome =
          caseDrafts.delete(
              processInstanceId,
              me,
              () -> {
                deleteRecordDraft(entity, processInstanceId);
                engineClient.deleteProcessInstance(processInstanceId);
              });
    } catch (HttpClientErrorException.NotFound e) {
      outcome = CaseDrafts.Outcome.NOT_FOUND;
    } catch (RecordSubmitted e) {
      outcome = CaseDrafts.Outcome.NOT_A_DRAFT;
    } catch (RegistryException e) {
      log.error("Could not delete the record draft of case {}: {}", processInstanceId, e.kind());
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(
              new ErrorResponse(
                  "registry_unavailable", "The draft could not be deleted; try again."));
    }
    return switch (outcome) {
      case DELETED -> {
        log.info("Deleted draft case {}.", processInstanceId);
        yield ResponseEntity.noContent().build();
      }
      case NOT_A_DRAFT -> {
        log.warn("Refused to delete case {} as a draft: it was submitted.", processInstanceId);
        yield ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ErrorResponse("not_a_draft", "The case has been submitted already."));
      }
      case NOT_FOUND -> {
        log.warn("Refused to delete case {} for {}: no such draft.", processInstanceId, me);
        yield ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ErrorResponse("not_found", "No such case."));
      }
    };
  }

  /** Must be read before the delete clears the record. */
  private String recordEntity(String processInstanceId) {
    return caseHistoryReader
        .find(processInstanceId)
        .map(r -> r.getServiceKey())
        .flatMap(formDescriptors::forProcess)
        .map(FormDescriptors.Descriptor::record)
        .orElse(null);
  }

  private void deleteRecordDraft(String entity, String processInstanceId) {
    if (entity != null
        && registryClient.deleteDraft(entity, processInstanceId)
            == RegistryClient.Deleted.SUBMITTED) {
      throw new RecordSubmitted();
    }
  }

  /** The record was submitted although no step is completed yet. */
  private static final class RecordSubmitted extends RuntimeException {}

  public record DraftsResponse(List<String> processInstanceIds) {}

  public record ErrorResponse(String code, String message) {}
}
