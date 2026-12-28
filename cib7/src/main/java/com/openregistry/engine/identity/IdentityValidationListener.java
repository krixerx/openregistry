package com.openregistry.engine.identity;

import java.util.Map;
import java.util.Optional;
import org.cibseven.bpm.engine.BadUserRequestException;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.TaskListener;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refuses a completion that changes an identity field: a read-only input can be bypassed by calling
 * the API. Checks the value about to be saved, so leaving the field out passes.
 */
public class IdentityValidationListener implements TaskListener {

  private static final Logger LOG = LoggerFactory.getLogger(IdentityValidationListener.class);

  private static final String FROM_ACCOUNT =
      "The field '%s' is set automatically from your verified account and cannot be changed.";
  private static final String FROM_RECORD =
      "The field '%s' is set from the person's registry record and cannot be changed here.";

  @Override
  public void notify(DelegateTask delegateTask) {
    String key = Identities.processKey(delegateTask.getProcessDefinitionId());
    Map<String, IdentityFieldRegistry.Source> bindings = IdentityFieldRegistry.bindingsFor(key);
    if (bindings == null || bindings.isEmpty()) {
      return;
    }

    if (checkSnapshot(delegateTask, key, bindings)) {
      return;
    }
    checkCaller(
        delegateTask, key, bindings, Context.getProcessEngineConfiguration().getIdentityService());
  }

  /** False when the case has no snapshot. */
  static boolean checkSnapshot(
      DelegateTask delegateTask, String key, Map<String, IdentityFieldRegistry.Source> bindings) {
    Optional<User> person = SnapshotIdentity.of(delegateTask);
    person.ifPresent(p -> check(delegateTask, key, bindings, p, "the case's person", FROM_RECORD));
    return person.isPresent();
  }

  static void checkCaller(
      DelegateTask delegateTask,
      String key,
      Map<String, IdentityFieldRegistry.Source> bindings,
      IdentityService identityService) {
    String userId = Identities.currentUserId(identityService);
    if (userId == null) {
      // No user to compare with. Engine authorization still guards the call.
      LOG.debug("No authenticated user completing {} task — skipping identity validation", key);
      return;
    }

    User user = identityService.createUserQuery().userId(userId).singleResult();
    if (user == null) {
      LOG.warn(
          "User '{}' not found in Keycloak — skipping identity validation for {}", userId, key);
      return;
    }

    check(delegateTask, key, bindings, user, "Keycloak user '" + userId + "'", FROM_ACCOUNT);
  }

  private static void check(
      DelegateTask delegateTask,
      String key,
      Map<String, IdentityFieldRegistry.Source> bindings,
      User user,
      String origin,
      String refusal) {
    bindings.forEach(
        (variable, source) -> {
          String trusted = source.resolve(user);
          Object submittedRaw = delegateTask.getVariable(variable);
          String submitted = submittedRaw == null ? "" : submittedRaw.toString();
          if (!source.matches(trusted, submitted)) {
            LOG.warn(
                "Rejected {} completion: '{}' submitted differs from {}", key, variable, origin);
            throw new BadUserRequestException(String.format(refusal, variable));
          }
        });
  }
}
