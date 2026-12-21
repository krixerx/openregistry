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
 * Adds the {@link CaseHistoryEventHandler} to the engine's custom history event handlers, next to
 * the default database handler, and a {@link CaseNameListener} to every process. The handler is
 * deliberately not a Spring bean: the starter would pick up a {@code HistoryEventHandler} bean on
 * its own.
 */
@Component
public class CaseHistoryPlugin extends AbstractProcessEnginePlugin {

  private final CaseEventOutbox outbox;
  private final CaseDataAllowlist allowlist;
  private final CaseEventDispatcher dispatcher;

  public CaseHistoryPlugin(
      CaseEventOutbox outbox, CaseDataAllowlist allowlist, CaseEventDispatcher dispatcher) {
    this.outbox = outbox;
    this.allowlist = allowlist;
    this.dispatcher = dispatcher;
  }

  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    if (configuration.getCustomHistoryEventHandlers() == null) {
      configuration.setCustomHistoryEventHandlers(new ArrayList<>());
    }
    CaseHistoryEventHandler handler =
        new CaseHistoryEventHandler(outbox, allowlist, dispatcher::nudge);
    configuration.getCustomHistoryEventHandlers().add(handler);
    if (configuration.getCustomPostBPMNParseListeners() == null) {
      configuration.setCustomPostBPMNParseListeners(new ArrayList<>());
    }
    ExecutionListener naming = new CaseNameListener(handler);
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
