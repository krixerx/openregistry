package com.openregistry.engine.casehistory;

import java.util.ArrayList;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.stereotype.Component;

/**
 * Adds the {@link CaseHistoryEventHandler} to the engine's custom history event handlers, next to
 * the default database handler. The handler is deliberately not a Spring bean: the starter would
 * pick up a {@code HistoryEventHandler} bean on its own.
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
    configuration
        .getCustomHistoryEventHandlers()
        .add(new CaseHistoryEventHandler(outbox, allowlist, dispatcher::nudge));
  }
}
