package com.openregistry.engine.casehistory;

import java.util.ArrayList;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.cibseven.bpm.engine.impl.util.xml.Element;
import org.springframework.stereotype.Component;

/**
 * Adds the case history handler and the case name listener. The handler is no Spring bean, because
 * the starter would register it a second time.
 */
@Component
public class CaseHistoryPlugin extends AbstractProcessEnginePlugin {

  private final CaseEventOutbox caseEventOutbox;
  private final CaseDataAllowlist caseDataAllowlist;
  private final CaseEventDispatcher caseEventDispatcher;

  public CaseHistoryPlugin(
      CaseEventOutbox caseEventOutbox,
      CaseDataAllowlist caseDataAllowlist,
      CaseEventDispatcher caseEventDispatcher) {
    this.caseEventOutbox = caseEventOutbox;
    this.caseDataAllowlist = caseDataAllowlist;
    this.caseEventDispatcher = caseEventDispatcher;
  }

  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    if (configuration.getCustomHistoryEventHandlers() == null) {
      configuration.setCustomHistoryEventHandlers(new ArrayList<>());
    }
    CaseHistoryEventHandler caseHistoryEventHandler =
        new CaseHistoryEventHandler(caseEventOutbox, caseDataAllowlist, caseEventDispatcher::nudge);
    configuration.getCustomHistoryEventHandlers().add(caseHistoryEventHandler);
    if (configuration.getCustomPostBPMNParseListeners() == null) {
      configuration.setCustomPostBPMNParseListeners(new ArrayList<>());
    }
    ExecutionListener naming = new CaseNameListener(caseHistoryEventHandler);
    configuration
        .getCustomPostBPMNParseListeners()
        .add(
            new AbstractBpmnParseListener() {
              @Override
              public void parseProcess(Element process, ProcessDefinitionEntity definition) {
                definition.addExecutionListener(ExecutionListener.EVENTNAME_START, naming);
              }
            });
  }
}
