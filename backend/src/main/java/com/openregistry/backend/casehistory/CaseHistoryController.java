package com.openregistry.backend.casehistory;

import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.security.CaseAccessService;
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

/**
 * The case history read API: the caller's own cases, one case's history, and every case for
 * reviewers. {@code SecurityConfig} lets only the reviewer roles reach {@code /api/review/**}.
 */
@RestController
public class CaseHistoryController {

  private static final Logger log = LoggerFactory.getLogger(CaseHistoryController.class);

  private final CaseHistoryReader records;
  private final CaseAccessService caseAccess;

  public CaseHistoryController(CaseHistoryReader records, CaseAccessService caseAccess) {
    this.records = records;
    this.caseAccess = caseAccess;
  }

  @GetMapping("/api/cases")
  public ResponseEntity<?> myCases(
      @RequestParam(name = "page", defaultValue = "0") int page,
      @RequestParam(name = "size", defaultValue = "20") int size) {
    String me = caseAccess.callerUsername();
    if (me == null) {
      return ResponseEntity.ok(new CaseViews.CasePage(List.of(), 0, page, size));
    }
    return ResponseEntity.ok(records.startedBy(me, page, size));
  }

  @GetMapping("/api/cases/count")
  public ResponseEntity<?> myCaseCount() {
    String me = caseAccess.callerUsername();
    return ResponseEntity.ok(new Count(me == null ? 0 : records.countStartedBy(me)));
  }

  @GetMapping("/api/cases/{processInstanceId}/history")
  public ResponseEntity<?> history(@PathVariable String processInstanceId) {
    Optional<CaseViews.CaseHistoryView> history =
        caseAccess.canAccessCase(processInstanceId)
            ? records.history(processInstanceId)
            : Optional.empty();
    if (history.isEmpty()) {
      log.warn(
          "Refused the history of case {} to {}: no access or no such case",
          processInstanceId,
          caseAccess.callerUsername());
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
    return ResponseEntity.ok(records.all(serviceFilter, statusFilter, page, size));
  }

  public record Count(long count) {}
}
