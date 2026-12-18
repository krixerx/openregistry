package com.openregistry.engine.owner;

import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.cibseven.bpm.engine.impl.util.xml.Element;
import org.springframework.stereotype.Component;

/**
 * Makes the case owner the {@code initiator} of an assisted case, before any other start listener
 * reads it: the grants, the identity prefill and every {@code ${initiator}} task then belong to the
 * person, not to the service account that started the case.
 */
@Component
public class CaseOwnerPlugin extends AbstractProcessEnginePlugin {

  static final String INITIATOR = "initiator";

  static final ExecutionListener SET_INITIATOR =
      (DelegateExecution execution) -> {
        if (execution.getVariable(CaseOwner.ON_BEHALF_OF) instanceof String owner
            && !owner.isBlank()) {
          execution.setVariable(INITIATOR, owner);
        }
      };

  /** Inserted first, so the listener runs before those other plugins add, whatever their order. */
  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    List<BpmnParseListener> listeners = configuration.getCustomPreBPMNParseListeners();
    if (listeners == null) {
      listeners = new ArrayList<>();
      configuration.setCustomPreBPMNParseListeners(listeners);
    }
    listeners.addFirst(
        new AbstractBpmnParseListener() {
          @Override
          public void parseProcess(
              Element processElement, ProcessDefinitionEntity processDefinition) {
            processDefinition.addExecutionListener(
                ExecutionListener.EVENTNAME_START, SET_INITIATOR);
          }
        });
  }
}
