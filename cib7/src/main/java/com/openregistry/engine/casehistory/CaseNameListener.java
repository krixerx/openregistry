package com.openregistry.engine.casehistory;

import com.openregistry.engine.identity.OwnerIdentity;
import java.util.Map;
import java.util.function.Function;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reports the owner's name for the case index when a case starts; no variable holds it. */
class CaseNameListener implements ExecutionListener {

  private static final Logger LOG = LoggerFactory.getLogger(CaseNameListener.class);

  private final CaseHistoryEventHandler caseHistoryEventHandler;
  private final Function<DelegateExecution, Map<String, String>> owner;

  CaseNameListener(CaseHistoryEventHandler caseHistoryEventHandler) {
    this(caseHistoryEventHandler, new OwnerIdentity()::of);
  }

  CaseNameListener(
      CaseHistoryEventHandler caseHistoryEventHandler,
      Function<DelegateExecution, Map<String, String>> owner) {
    this.caseHistoryEventHandler = caseHistoryEventHandler;
    this.owner = owner;
  }

  /** A failed lookup never stops the start. */
  @Override
  public void notify(DelegateExecution execution) {
    String caseId = execution.getProcessInstanceId();
    if (execution.getSuperExecution() != null) {
      return;
    }
    Map<String, String> identity;
    try {
      identity = owner.apply(execution);
    } catch (RuntimeException e) {
      LOG.warn("No applicant name for case {}: {}", caseId, e.getClass().getSimpleName());
      return;
    }
    String name =
        (identity.getOrDefault("givenName", "") + " " + identity.getOrDefault("familyName", ""))
            .trim();
    if (!name.isEmpty()) {
      caseHistoryEventHandler.named(caseId, name);
    }
  }
}
