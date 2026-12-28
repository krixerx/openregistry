package com.openregistry.engine.identity;

import com.openregistry.engine.language.CaseLanguageListener;
import com.openregistry.engine.owner.AssistedTaskListener;
import com.openregistry.engine.policy.VariablePolicy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.delegate.Expression;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.cibseven.bpm.engine.impl.pvm.process.ActivityImpl;
import org.cibseven.bpm.engine.impl.pvm.process.ScopeImpl;
import org.cibseven.bpm.engine.impl.task.TaskDefinition;
import org.cibseven.bpm.engine.impl.util.xml.Element;

/**
 * Adds the identity, case language, assisted start and {@code completedBy} listeners to the parsed
 * processes, because generated BPMN could miss them.
 */
public class IdentityBpmnParseListener extends AbstractBpmnParseListener {

  private static final String INITIATOR_ASSIGNEE = "${initiator}";

  private final ExecutionListener populationListener = new IdentityPopulationListener();
  private final TaskListener validationListener = new IdentityValidationListener();
  private final ExecutionListener languageListener = new CaseLanguageListener();
  private final TaskListener assistedTaskListener = new AssistedTaskListener();

  /** Process key to form id to variable to source. */
  private final Map<String, Map<String, Map<String, IdentityFieldRegistry.Source>>> completedBy;

  public IdentityBpmnParseListener() {
    this(List.of());
  }

  public IdentityBpmnParseListener(Collection<VariablePolicy> policies) {
    this.completedBy = IdentityFieldRegistry.completedByFromPolicies(policies);
  }

  @Override
  public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
    processDefinition.addExecutionListener(ExecutionListener.EVENTNAME_START, languageListener);
    processDefinition.addExecutionListener(ExecutionListener.EVENTNAME_START, populationListener);
  }

  @Override
  public void parseUserTask(Element userTaskElement, ScopeImpl scope, ActivityImpl activity) {
    if (!(activity.getActivityBehavior() instanceof UserTaskActivityBehavior behavior)) {
      return;
    }
    TaskDefinition taskDefinition = behavior.getTaskDefinition();
    String formId = userTaskElement.attributeNS(BpmnParse.CAMUNDA_BPMN_EXTENSIONS_NS, "formRef");
    Map<String, Map<String, IdentityFieldRegistry.Source>> forms =
        activity.getProcessDefinition() instanceof ProcessDefinitionEntity definition
            ? completedBy.get(definition.getKey())
            : null;
    if (formId != null && forms != null) {
      Map<String, IdentityFieldRegistry.Source> bindings = forms.get(formId);
      if (bindings != null && !bindings.isEmpty()) {
        taskDefinition.addTaskListener(
            TaskListener.EVENTNAME_COMPLETE, new CompletedByListener(bindings));
      }
    }
    Expression assignee = taskDefinition.getAssigneeExpression();
    if (assignee != null && INITIATOR_ASSIGNEE.equals(assignee.getExpressionText())) {
      taskDefinition.addTaskListener(TaskListener.EVENTNAME_COMPLETE, validationListener);
      taskDefinition.addTaskListener(TaskListener.EVENTNAME_CREATE, assistedTaskListener);
      taskDefinition.addTaskListener(TaskListener.EVENTNAME_ASSIGNMENT, assistedTaskListener);
    }
  }
}
