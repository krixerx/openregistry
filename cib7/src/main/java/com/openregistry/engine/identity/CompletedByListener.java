package com.openregistry.engine.identity;

import java.util.Map;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sets the variables a policy names in {@code completedBy} from the user who completes the task.
 * Runs after the submitted values, so it wins; an unknown name or email becomes {@code ""}.
 */
public class CompletedByListener implements TaskListener {

  private static final Logger LOG = LoggerFactory.getLogger(CompletedByListener.class);

  private final Map<String, IdentityFieldRegistry.Source> bindings;

  public CompletedByListener(Map<String, IdentityFieldRegistry.Source> bindings) {
    this.bindings = Map.copyOf(bindings);
  }

  @Override
  public void notify(DelegateTask delegateTask) {
    IdentityService identityService = Context.getProcessEngineConfiguration().getIdentityService();
    apply(delegateTask, bindings, identityService);
  }

  static void apply(
      DelegateTask task,
      Map<String, IdentityFieldRegistry.Source> bindings,
      IdentityService identityService) {
    String userId = Identities.currentUserId(identityService);
    User user =
        userId == null ? null : identityService.createUserQuery().userId(userId).singleResult();
    if (user == null) {
      LOG.warn(
          "No resolvable user completing task '{}' (user '{}'); completedBy variables {} cleared",
          task.getTaskDefinitionKey(),
          userId,
          bindings.keySet());
    }
    bindings.forEach(
        (variable, source) -> {
          String value;
          if (user != null) {
            value = source.resolve(user);
          } else if (source == IdentityFieldRegistry.Source.USER_ID && userId != null) {
            value = userId;
          } else {
            value = "";
          }
          task.getExecution().setVariable(variable, value);
        });
  }
}
