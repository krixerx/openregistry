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
 * Lets an applicant throw away a case they opened but never submitted. Opening a service starts the
 * process instance right away, so without this every abandoned form stays in "My cases" for good.
 *
 * <p>A case is a draft while its case history record is running and none of its user steps is
 * completed. Only the user who started it may delete it; reviewers read every case but act as the
 * applicant on none. Applicants hold no DELETE grant in the engine, so the delete runs here with
 * the service account after these checks. Non-owners and unknown ids get the same 404, a submitted
 * case gets 409. A service with a case record loses the record's draft row first, so a registry
 * failure leaves the case in place to retry; a record already submitted makes the case no draft.
 */
@RestController
@RequestMapping("/api/cases")
@Tag(name = "Cases")
public class DraftCaseController {

  private static final Logger log = LoggerFactory.getLogger(DraftCaseController.class);

  private final CaseAccessService caseAccess;
  private final CaseHistoryReader records;
  private final CaseDrafts drafts;
  private final EngineClient engine;
  private final FormDescriptors descriptors;
  private final RegistryClient registry;

  public DraftCaseController(
      CaseAccessService caseAccess,
      CaseHistoryReader records,
      CaseDrafts drafts,
      EngineClient engine,
      FormDescriptors descriptors,
      RegistryClient registry) {
    this.caseAccess = caseAccess;
    this.records = records;
    this.drafts = drafts;
    this.engine = engine;
    this.descriptors = descriptors;
    this.registry = registry;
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
    String me = caseAccess.callerUsername();
    if (me == null) {
      return ResponseEntity.ok(new DraftsResponse(List.of()));
    }
    return ResponseEntity.ok(new DraftsResponse(records.draftIdsStartedBy(me)));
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
      description = "The case record could not be updated (registry_unavailable); try again.")
  public ResponseEntity<?> delete(@PathVariable String processInstanceId) {
    String me = caseAccess.callerUsername();
    CaseDrafts.Outcome outcome;
    String entity = recordEntity(processInstanceId);
    try {
      outcome =
          drafts.delete(
              processInstanceId,
              me,
              () -> {
                deleteRecordDraft(entity, processInstanceId);
                engine.deleteProcessInstance(processInstanceId);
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

  /** Read before the delete, which clears the history record in the same transaction. */
  private String recordEntity(String processInstanceId) {
    return records
        .find(processInstanceId)
        .map(r -> r.getServiceKey())
        .flatMap(descriptors::forProcess)
        .map(FormDescriptors.Descriptor::record)
        .orElse(null);
  }

  private void deleteRecordDraft(String entity, String processInstanceId) {
    if (entity != null
        && registry.deleteDraft(entity, processInstanceId) == RegistryClient.Deleted.SUBMITTED) {
      throw new RecordSubmitted();
    }
  }

  /** The case record was submitted although no user step completed yet. */
  private static final class RecordSubmitted extends RuntimeException {}

  public record DraftsResponse(List<String> processInstanceIds) {}

  public record ErrorResponse(String code, String message) {}
}
