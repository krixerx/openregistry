package com.openregistry.engine.identity;

import com.openregistry.engine.owner.CaseOwner;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.identity.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The bean {@code caseOwner}: the case owner's given name, family name and email, from the assisted
 * case's {@code personSnapshot} or the owner's Keycloak account; unknown keys are absent.
 */
@Component("caseOwner")
public class OwnerIdentity {

  private static final Logger LOG = LoggerFactory.getLogger(OwnerIdentity.class);

  public Map<String, String> of(DelegateExecution execution) {
    Optional<User> person = SnapshotIdentity.of(execution);
    if (person.isEmpty()) {
      String userId = CaseOwner.of(execution);
      if (userId == null && execution.getVariable("initiator") instanceof String initiator) {
        userId = initiator;
      }
      if (userId != null && !CaseOwner.isPerson(userId)) {
        person =
            Optional.ofNullable(
                execution
                    .getProcessEngineServices()
                    .getIdentityService()
                    .createUserQuery()
                    .userId(userId)
                    .singleResult());
      }
    }
    Map<String, String> owner = new LinkedHashMap<>();
    if (person.isEmpty()) {
      LOG.warn("No owner identity for case {}", execution.getProcessInstanceId());
      return owner;
    }
    put(owner, "givenName", IdentityFieldRegistry.Source.GIVEN_NAME.resolve(person.get()));
    put(owner, "familyName", IdentityFieldRegistry.Source.FAMILY_NAME.resolve(person.get()));
    put(owner, "email", IdentityFieldRegistry.Source.EMAIL.resolve(person.get()));
    return owner;
  }

  private static void put(Map<String, String> owner, String key, String value) {
    if (value != null && !value.isBlank()) {
      owner.put(key, value);
    }
  }
}
