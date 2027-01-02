package com.openregistry.backend.casehistory;

import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * Deletes a draft case under the lock of its record, so no step can complete meanwhile. If the
 * engine fails, the record stays as it was.
 */
@Service
public class CaseDrafts {

  public enum Outcome {
    DELETED,
    NOT_FOUND,
    NOT_A_DRAFT
  }

  private final CaseLock caseLock;
  private final CaseHistoryRepository cases;
  private final CaseHistoryStepRepository steps;

  public CaseDrafts(
      CaseLock caseLock, CaseHistoryRepository cases, CaseHistoryStepRepository steps) {
    this.caseLock = caseLock;
    this.cases = cases;
    this.steps = steps;
  }

  /** A case without a record is not found: its first form may be done already. */
  public Outcome delete(String processInstanceId, String starter, Runnable engineDelete) {
    return caseLock.hold(
        processInstanceId, () -> deleteLocked(processInstanceId, starter, engineDelete));
  }

  private Outcome deleteLocked(String processInstanceId, String starter, Runnable engineDelete) {
    CaseHistory record = cases.findById(processInstanceId).orElse(null);
    if (record == null
        || record.isDeleted()
        || starter == null
        || !starter.equals(record.getStartedBy())) {
      return Outcome.NOT_FOUND;
    }
    if (!CaseHistory.RUNNING.equals(record.getStatus())) {
      return Outcome.NOT_FOUND;
    }
    if (steps.hasCompletedUserStep(processInstanceId)) {
      return Outcome.NOT_A_DRAFT;
    }
    steps.deleteByProcessInstanceId(processInstanceId);
    record.markDeleted(Instant.now());
    engineDelete.run();
    return Outcome.DELETED;
  }
}
