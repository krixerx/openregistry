package com.openregistry.engine.casenumber;

import com.openregistry.engine.policy.VariablePolicy;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;

/**
 * Sets the next case number as the business key and as {@code caseNumber}, replacing any key the
 * start carried.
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
