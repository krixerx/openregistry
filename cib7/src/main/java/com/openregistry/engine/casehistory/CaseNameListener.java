package com.openregistry.engine.casehistory;

import com.openregistry.engine.identity.OwnerIdentity;
import java.util.Map;
import java.util.function.Function;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process-start listener that gives every case its applicant's name in the case index, from the
 * case owner's identity, whatever the service; the name is not written to a variable.
 */
class CaseNameListener implements ExecutionListener {

  private static final Logger LOG = LoggerFactory.getLogger(CaseNameListener.class);

  private final CaseHistoryEventHandler handler;
  private final Function<DelegateExecution, Map<String, String>> owner;

  CaseNameListener(CaseHistoryEventHandler handler) {
    this(handler, new OwnerIdentity()::of);
  }

  CaseNameListener(
      CaseHistoryEventHandler handler, Function<DelegateExecution, Map<String, String>> owner) {
    this.handler = handler;
    this.owner = owner;
  }

  /** A sub-process gets no name of its own, and a failed lookup never stops the case starting. */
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
      handler.named(caseId, name);
    }
  }
}
