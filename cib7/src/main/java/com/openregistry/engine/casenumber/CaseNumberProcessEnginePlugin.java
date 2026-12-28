package com.openregistry.engine.casenumber;

import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.cibseven.bpm.engine.impl.util.xml.Element;
import org.springframework.stereotype.Component;

/** Adds a {@link CaseNumberListener} to every process whose policy has a {@code caseNumber}. */
@Component
public class CaseNumberProcessEnginePlugin extends AbstractProcessEnginePlugin {

  private final VariablePolicyRegistry policies;
  private final CaseNumberCounter counter;

  public CaseNumberProcessEnginePlugin(VariablePolicyRegistry policies, CaseNumberCounter counter) {
    this.policies = policies;
    this.counter = counter;
  }

  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    List<BpmnParseListener> listeners = configuration.getCustomPreBPMNParseListeners();
    if (listeners == null) {
      listeners = new ArrayList<>();
      configuration.setCustomPreBPMNParseListeners(listeners);
    }
    listeners.add(
        new AbstractBpmnParseListener() {
          @Override
          public void parseProcess(Element element, ProcessDefinitionEntity definition) {
            VariablePolicy policy = policies.all().get(definition.getKey());
            if (policy != null && policy.caseNumber() != null) {
              definition.addExecutionListener(
                  ExecutionListener.EVENTNAME_START,
                  new CaseNumberListener(counter, definition.getKey(), policy.caseNumber()));
            }
          }
        });
  }
}
