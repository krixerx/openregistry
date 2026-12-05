package com.openregistry.backend.casehistory;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes a draft case: under the record's row lock, so the ingest cannot apply a completed step
 * between the draft check and the delete, and with the tombstone written in the same transaction as
 * the engine delete, so an engine failure leaves the record as it was.
 */
@Service
public class CaseDrafts {

  /** What a delete came to. */
  public enum Outcome {
    DELETED,
    NOT_FOUND,
    NOT_A_DRAFT
  }

  private final CaseHistoryRepository cases;
  private final CaseHistoryStepRepository steps;

  public CaseDrafts(CaseHistoryRepository cases, CaseHistoryStepRepository steps) {
    this.cases = cases;
    this.steps = steps;
  }

  /**
   * A case the backend holds no record of yet cannot be proven a draft, so it is not found: the
   * engine may have run its first form already while delivery lags.
   */
  @Transactional
  public Outcome delete(String processInstanceId, String starter, Runnable engineDelete) {
    CaseHistory record = cases.lockById(processInstanceId).orElse(null);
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
