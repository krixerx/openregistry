package com.openregistry.backend.casehistory;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own cases, one case's history, and every case for reviewers. */
@RestController
@Tag(name = "Cases")
public class CaseHistoryController {

  private static final Logger log = LoggerFactory.getLogger(CaseHistoryController.class);

  private final CaseHistoryReader caseHistoryReader;
  private final CaseAccessService caseAccessService;

  public CaseHistoryController(
      CaseHistoryReader caseHistoryReader, CaseAccessService caseAccessService) {
    this.caseHistoryReader = caseHistoryReader;
    this.caseAccessService = caseAccessService;
  }

  @GetMapping("/api/cases")
  @Operation(
      summary = "List the caller's cases",
      description = "The cases the caller started, newest first, one page at a time.")
  @ApiResponse(
      responseCode = "200",
      description = "One page of cases.",
      content = @Content(schema = @Schema(implementation = CaseViews.CasePage.class)))
  public ResponseEntity<?> myCases(
      @Parameter(description = "The page, from 0.") @RequestParam(name = "page", defaultValue = "0")
          int page,
      @Parameter(description = "Cases per page.") @RequestParam(name = "size", defaultValue = "20")
          int size) {
    String me = caseAccessService.callerUsername();
    if (me == null) {
      return ResponseEntity.ok(new CaseViews.CasePage(List.of(), 0, page, size));
    }
    return ResponseEntity.ok(caseHistoryReader.startedBy(me, page, size));
  }

  @GetMapping("/api/cases/count")
  @Operation(
      summary = "Count the caller's cases",
      description = "How many cases the caller started.")
  @ApiResponse(
      responseCode = "200",
      description = "The count.",
      content = @Content(schema = @Schema(implementation = Count.class)))
  public ResponseEntity<?> myCaseCount() {
    String me = caseAccessService.callerUsername();
    return ResponseEntity.ok(new Count(me == null ? 0 : caseHistoryReader.countStartedBy(me)));
  }

  @GetMapping("/api/cases/{processInstanceId}/history")
  @Operation(
      summary = "Read a case's history",
      description =
          "One of the caller's cases with its steps, in order, and the data recorded so far.")
  @ApiResponse(
      responseCode = "200",
      description = "The case and its steps.",
      content = @Content(schema = @Schema(implementation = CaseViews.CaseHistoryView.class)))
  @ApiResponse(responseCode = "404", description = "No such case, or not the caller's.")
  public ResponseEntity<?> history(@PathVariable String processInstanceId) {
    Optional<CaseViews.CaseHistoryView> history =
        caseAccessService.canAccessCase(processInstanceId)
            ? caseHistoryReader.history(processInstanceId)
            : Optional.empty();
    if (history.isEmpty()) {
      log.warn(
          "Refused the history of case {} to {}: no access or no such case",
          processInstanceId,
          caseAccessService.callerUsername());
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .body(new ApiError("not_found", "No such case."));
    }
    return ResponseEntity.ok(history.get());
  }

  @GetMapping("/api/review/cases")
  public ResponseEntity<?> allCases(
      @RequestParam(name = "page", defaultValue = "0") int page,
      @RequestParam(name = "size", defaultValue = "20") int size,
      @RequestParam(name = "service", required = false) String service,
      @RequestParam(name = "status", required = false) String status) {
    String serviceFilter = service == null || service.isBlank() ? null : service;
    String statusFilter = status == null || status.isBlank() ? null : status;
    if (statusFilter != null && !CaseHistoryReader.STATUSES.contains(statusFilter)) {
      return ResponseEntity.badRequest()
          .body(new ApiError("bad_request", "status must be running, completed or cancelled."));
    }
    return ResponseEntity.ok(caseHistoryReader.all(serviceFilter, statusFilter, page, size));
  }

  public record Count(long count) {}
}
