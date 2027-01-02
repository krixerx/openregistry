package com.openregistry.engine.casenumber;

import com.openregistry.engine.policy.VariablePolicy;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;

/**
 * Sets the next case number as the business key and as {@code caseNumber}, replacing any key the
 * start carried.
 */
public class CaseNumberListener implements ExecutionListener {

  private final CaseNumberCounter caseNumberCounter;
  private final String processKey;
  private final VariablePolicy.CaseNumber format;

  public CaseNumberListener(
      CaseNumberCounter caseNumberCounter, String processKey, VariablePolicy.CaseNumber format) {
    this.caseNumberCounter = caseNumberCounter;
    this.processKey = processKey;
    this.format = format;
  }

  @Override
  public void notify(DelegateExecution execution) {
    String caseNumber = format.format(caseNumberCounter.next(processKey));
    execution.setProcessBusinessKey(caseNumber);
    execution.setVariable(VariablePolicy.CASE_NUMBER_VARIABLE, caseNumber);
  }
}
