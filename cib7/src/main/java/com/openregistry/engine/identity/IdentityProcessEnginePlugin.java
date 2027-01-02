package com.openregistry.engine.identity;

import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.stereotype.Component;

/** Registers {@link IdentityBpmnParseListener} on the engine. */
@Component
public class IdentityProcessEnginePlugin extends AbstractProcessEnginePlugin {

  private final VariablePolicyRegistry variablePolicyRegistry;

  public IdentityProcessEnginePlugin(VariablePolicyRegistry variablePolicyRegistry) {
    this.variablePolicyRegistry = variablePolicyRegistry;
  }

  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    List<BpmnParseListener> preParseListeners = configuration.getCustomPreBPMNParseListeners();
    if (preParseListeners == null) {
      preParseListeners = new ArrayList<>();
      configuration.setCustomPreBPMNParseListeners(preParseListeners);
    }
    preParseListeners.add(new IdentityBpmnParseListener(variablePolicyRegistry.all().values()));
  }
}
