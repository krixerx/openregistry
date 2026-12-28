package com.openregistry.engine.owner;

import java.util.Objects;
import org.cibseven.bpm.engine.BadUserRequestException;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.TaskListener;

/**
 * Opens the applicant tasks of an assisted case to civil servants, but refuses any assignee other
 * than the case owner.
 */
public class AssistedTaskListener implements TaskListener {

  static final String CIVIL_SERVANT = "civil-servant";

  @Override
  public void notify(DelegateTask task) {
    if (!(task.getVariable(CaseOwner.ASSISTED_BY) instanceof String operator)
        || operator.isBlank()) {
      return;
    }
    if (EVENTNAME_CREATE.equals(task.getEventName())) {
      task.addCandidateGroup(CIVIL_SERVANT);
    } else if (EVENTNAME_ASSIGNMENT.equals(task.getEventName())
        && !Objects.equals(task.getAssignee(), task.getVariable("initiator"))) {
      throw new BadUserRequestException(
          "The applicant task of an assisted case stays with its owner.");
    }
  }
}
