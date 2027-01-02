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
  private final CaseHistoryRepository caseHistoryRepository;
  private final CaseHistoryStepRepository caseHistoryStepRepository;

  public CaseDrafts(
      CaseLock caseLock,
      CaseHistoryRepository caseHistoryRepository,
      CaseHistoryStepRepository caseHistoryStepRepository) {
    this.caseLock = caseLock;
    this.caseHistoryRepository = caseHistoryRepository;
    this.caseHistoryStepRepository = caseHistoryStepRepository;
  }

  /** A case without a record is not found: its first form may be done already. */
  public Outcome delete(String processInstanceId, String starter, Runnable engineDelete) {
    return caseLock.hold(
        processInstanceId, () -> deleteLocked(processInstanceId, starter, engineDelete));
  }

  private Outcome deleteLocked(String processInstanceId, String starter, Runnable engineDelete) {
    CaseHistory record = caseHistoryRepository.findById(processInstanceId).orElse(null);
    if (record == null
        || record.isDeleted()
        || starter == null
        || !starter.equals(record.getStartedBy())) {
      return Outcome.NOT_FOUND;
    }
    if (!CaseHistory.RUNNING.equals(record.getStatus())) {
      return Outcome.NOT_FOUND;
    }
    if (caseHistoryStepRepository.hasCompletedUserStep(processInstanceId)) {
      return Outcome.NOT_A_DRAFT;
    }
    caseHistoryStepRepository.deleteByProcessInstanceId(processInstanceId);
    record.markDeleted(Instant.now());
    engineDelete.run();
    return Outcome.DELETED;
  }
}
