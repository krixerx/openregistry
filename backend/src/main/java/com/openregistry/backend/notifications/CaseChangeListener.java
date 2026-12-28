package com.openregistry.backend.notifications;

import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tells the applicant's open streams about a stored change. On its own thread, because the request
 * still holds a database connection and a second one could exhaust the pool.
 */
@Component
class CaseChangeListener {

  private static final Logger log = LoggerFactory.getLogger(CaseChangeListener.class);

  private final CaseHistoryRepository cases;
  private final ChangeStreams streams;
  private final ExecutorService lookups = Executors.newSingleThreadExecutor();

  CaseChangeListener(CaseHistoryRepository cases, ChangeStreams streams) {
    this.cases = cases;
    this.streams = streams;
  }

  /** The change is stored, so a failure here must not fail the request. */
  @TransactionalEventListener(fallbackExecution = true)
  public void onCaseChanged(CaseChanged change) {
    if (streams.openCount() == 0) {
      return;
    }
    try {
      lookups.execute(() -> tell(change.processInstanceId()));
    } catch (RuntimeException e) {
      log.error("Telling the open pages about a case change failed", e);
    }
  }

  private void tell(String processInstanceId) {
    try {
      cases
          .findById(processInstanceId)
          .filter(record -> !record.isDeleted())
          .map(CaseHistory::getStartedBy)
          .ifPresent(applicant -> streams.changed(applicant, processInstanceId));
    } catch (RuntimeException e) {
      log.error("Telling the open pages about a case change failed", e);
    }
  }

  @PreDestroy
  void stop() {
    lookups.shutdown();
  }
}
