package com.openregistry.engine.identity;

import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.util.ArrayList;
import java.util.List;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.stereotype.Component;

/**
 * Registers {@link IdentityBpmnParseListener} as a custom pre-parse listener so every deployed
 * process gets applicant-identity prefill (at start) and tamper validation (on applicant task
 * completion).
 *
 * <p>The CIB seven Spring Boot starter discovers every {@code ProcessEnginePlugin} bean and wires
 * it into the engine — the same mechanism that activates {@code OutboundCredentialsInterceptor} and
 * {@code KeycloakIdentityProvider}.
 */
@Component
public class IdentityProcessEnginePlugin extends AbstractProcessEnginePlugin {

  private final VariablePolicyRegistry policies;

  /**
   * @param policies this engine's variable policies, for their {@code completedBy} sections
   */
  public IdentityProcessEnginePlugin(VariablePolicyRegistry policies) {
    this.policies = policies;
  }

  @Override
  public void preInit(ProcessEngineConfigurationImpl configuration) {
    List<BpmnParseListener> preParseListeners = configuration.getCustomPreBPMNParseListeners();
    if (preParseListeners == null) {
      preParseListeners = new ArrayList<>();
      configuration.setCustomPreBPMNParseListeners(preParseListeners);
    }
    preParseListeners.add(new IdentityBpmnParseListener(policies.all().values()));
  }
}
