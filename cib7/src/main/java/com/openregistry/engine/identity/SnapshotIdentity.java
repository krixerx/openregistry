package com.openregistry.engine.identity;

import com.openregistry.engine.owner.CaseOwner;
import java.util.Optional;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.impl.persistence.entity.UserEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The person of an assisted case as the identity sources see them: name and primary email from the
 * {@code personSnapshot} the backend took from the registry at start, instead of anyone's Keycloak
 * profile. Neither the civil servant nor the person can change these fields in a form.
 */
final class SnapshotIdentity {

  private static final Logger LOG = LoggerFactory.getLogger(SnapshotIdentity.class);

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private SnapshotIdentity() {}

  /**
   * The snapshot's person, or empty for a self-started case. A snapshot that cannot be read gives a
   * person with empty fields, so the case never falls back to the caller's profile.
   */
  static Optional<User> of(DelegateExecution execution) {
    return of(execution, execution.getProcessInstanceId());
  }

  static Optional<User> of(DelegateTask task) {
    return of(task, task.getProcessInstanceId());
  }

  private static Optional<User> of(VariableScope scope, String processInstanceId) {
    Object raw = scope.getVariable(CaseOwner.PERSON_SNAPSHOT);
    if (raw == null) {
      return Optional.empty();
    }
    UserEntity person = new UserEntity();
    try {
      JsonNode snapshot = JSON.readTree(raw.toString());
      person.setFirstName(text(snapshot.path("givenName")));
      person.setLastName(text(snapshot.path("familyName")));
      for (JsonNode contact : snapshot.path("contacts")) {
        if ("email".equals(text(contact.path("kind"))) && contact.path("primary").asBoolean()) {
          person.setEmail(text(contact.path("value")));
        }
      }
    } catch (JacksonException e) {
      LOG.warn(
          "Unreadable personSnapshot in case {}; identity fields left empty", processInstanceId);
      person.setFirstName("");
      person.setLastName("");
      person.setEmail("");
    }
    return Optional.of(person);
  }

  private static String text(JsonNode node) {
    return node.isString() ? node.asString() : "";
  }
}
