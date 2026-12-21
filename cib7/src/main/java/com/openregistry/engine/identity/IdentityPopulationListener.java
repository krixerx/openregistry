package com.openregistry.engine.identity;

import com.openregistry.engine.owner.CaseOwner;
import java.util.Map;
import java.util.Optional;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process-start execution listener that writes the service's identity variables (name, email), so
 * the applicant never types what is already known: from the case's {@code personSnapshot} in an
 * assisted case, otherwise from the owner's Keycloak profile. The SPA renders them read-only and
 * {@link IdentityValidationListener} checks them again on completion.
 *
 * <p>No-ops when no account owns a self-started case or its user cannot be resolved; the form then
 * falls back to manual entry.
 */
public class IdentityPopulationListener implements ExecutionListener {

  private static final Logger LOG = LoggerFactory.getLogger(IdentityPopulationListener.class);

  @Override
  public void notify(DelegateExecution execution) {
    String key = Identities.processKey(execution.getProcessDefinitionId());
    Map<String, IdentityFieldRegistry.Source> bindings = IdentityFieldRegistry.bindingsFor(key);
    if (bindings == null || bindings.isEmpty()) {
      return;
    }

    if (prefillFromSnapshot(execution, bindings)) {
      return;
    }

    IdentityService identityService = Context.getProcessEngineConfiguration().getIdentityService();
    String userId = CaseOwner.of(execution);
    if (userId == null || CaseOwner.isPerson(userId)) {
      LOG.debug("No account owns the start of {} — skipping identity prefill", key);
      return;
    }

    User user = identityService.createUserQuery().userId(userId).singleResult();
    if (user == null) {
      LOG.warn("User '{}' not found in Keycloak — skipping identity prefill for {}", userId, key);
      return;
    }

    bindings.forEach((variable, source) -> execution.setVariable(variable, source.resolve(user)));
    LOG.debug(
        "Prefilled {} identity variables for {} from Keycloak user '{}'",
        bindings.keySet(),
        key,
        userId);
  }

  /** The assisted path: the case's person snapshot; false when the case has none. */
  static boolean prefillFromSnapshot(
      DelegateExecution execution, Map<String, IdentityFieldRegistry.Source> bindings) {
    Optional<User> person = SnapshotIdentity.of(execution);
    person.ifPresent(
        p ->
            bindings.forEach(
                (variable, source) -> execution.setVariable(variable, source.resolve(p))));
    return person.isPresent();
  }
}
