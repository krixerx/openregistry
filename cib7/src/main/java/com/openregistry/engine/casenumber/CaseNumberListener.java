package com.openregistry.engine.casenumber;

import com.openregistry.engine.policy.VariablePolicy;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;

/**
 * Process start listener for a process whose policy has a {@code caseNumber} section: takes the
 * next counter value, formats it and sets it as the process instance's business key and as the
 * variable {@code caseNumber} (platform API 3.2). Whatever business key the start carried is
 * replaced, so the case number is always the engine's.
 */
public class CaseNumberListener implements ExecutionListener {

  private final CaseNumberCounter counter;
  private final String processKey;
  private final VariablePolicy.CaseNumber format;

  public CaseNumberListener(
      CaseNumberCounter counter, String processKey, VariablePolicy.CaseNumber format) {
    this.counter = counter;
    this.processKey = processKey;
    this.format = format;
  }

  @Override
  public void notify(DelegateExecution execution) {
    String caseNumber = format.format(counter.next(processKey));
    execution.setProcessBusinessKey(caseNumber);
    execution.setVariable(VariablePolicy.CASE_NUMBER_VARIABLE, caseNumber);
  }
}
