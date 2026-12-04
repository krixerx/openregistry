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
 * Complete-event task listener for a policy's {@code completedBy} section (platform API 3.2): sets
 * each bound variable from the signed-in user who completes the task, for example the registrar's
 * name on a review form.
 *
 * <p>The variable is trusted because no client may write it: {@code VariablePolicyRegistry} refuses
 * a policy that lists it as writable, so {@code VariableWritePolicyFilter} answers 403 to a request
 * that sends it. This listener runs after the submitted variables are set, so it also wins over a
 * value an administrator (who bypasses the filter) sends. Without an authenticated user, or when
 * the user cannot be resolved, a name or email is set to {@code ""} rather than left at an earlier
 * round's value; the user id is set whenever it is known.
 */
public class CompletedByListener implements TaskListener {

  private static final Logger LOG = LoggerFactory.getLogger(CompletedByListener.class);

  private final Map<String, IdentityFieldRegistry.Source> bindings;

  /**
   * @param bindings variable to source for the form this listener is attached to
   */
  public CompletedByListener(Map<String, IdentityFieldRegistry.Source> bindings) {
    this.bindings = Map.copyOf(bindings);
  }

  @Override
  public void notify(DelegateTask delegateTask) {
    IdentityService identityService = Context.getProcessEngineConfiguration().getIdentityService();
    apply(delegateTask, bindings, identityService);
  }

  /** Sets every bound variable on the task's process scope; separated for unit tests. */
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
