package com.openregistry.engine.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.cibseven.bpm.engine.BadUserRequestException;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.identity.UserQuery;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.cibseven.spin.Spin;
import org.junit.jupiter.api.Test;

/**
 * An assisted case's identity fields come from its person snapshot, on prefill and on completion,
 * whoever is signed in.
 */
class SnapshotIdentityTest {

  private static final String SNAPSHOT =
      "{\"personId\":\"p1\",\"givenName\":\"Bart\",\"familyName\":\"Simpson\",\"contacts\":["
          + "{\"kind\":\"email\",\"value\":\"old@example.com\",\"primary\":false},"
          + "{\"kind\":\"email\",\"value\":\"bart@example.com\",\"primary\":true},"
          + "{\"kind\":\"mobile\",\"value\":\"+372 5555 0001\",\"primary\":true}]}";

  private static final Map<String, IdentityFieldRegistry.Source> BINDINGS =
      Map.of(
          "firstName", IdentityFieldRegistry.Source.GIVEN_NAME,
          "lastName", IdentityFieldRegistry.Source.FAMILY_NAME,
          "applicantEmail", IdentityFieldRegistry.Source.EMAIL);

  @Test
  void readsNameAndPrimaryEmailFromTheSnapshot() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("personSnapshot")).thenReturn(Spin.JSON(SNAPSHOT));

    User person = SnapshotIdentity.of(execution).orElseThrow();

    assertThat(person.getFirstName()).isEqualTo("Bart");
    assertThat(person.getLastName()).isEqualTo("Simpson");
    assertThat(person.getEmail()).isEqualTo("bart@example.com");
  }

  @Test
  void aSelfStartedCaseHasNoSnapshotPerson() {
    assertThat(SnapshotIdentity.of(mock(DelegateExecution.class))).isEmpty();
  }

  @Test
  void anUnreadableSnapshotGivesEmptyFieldsNotTheCallersProfile() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("personSnapshot")).thenReturn("not json");

    User person = SnapshotIdentity.of(execution).orElseThrow();

    assertThat(person.getFirstName()).isEmpty();
    assertThat(person.getEmail()).isEmpty();
  }

  @Test
  void theStartPrefillsTheFieldsFromTheSnapshot() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("personSnapshot")).thenReturn(Spin.JSON(SNAPSHOT));

    assertThat(IdentityPopulationListener.prefillFromSnapshot(execution, BINDINGS)).isTrue();

    verify(execution).setVariable("firstName", "Bart");
    verify(execution).setVariable("lastName", "Simpson");
    verify(execution).setVariable("applicantEmail", "bart@example.com");
  }

  @Test
  void aCompletionMatchingTheSnapshotPasses() {
    DelegateTask task =
        task(
            Map.of(
                "firstName", "Bart", "lastName", "Simpson", "applicantEmail", "BART@example.com"));

    assertThat(IdentityValidationListener.checkSnapshot(task, "anyService", BINDINGS)).isTrue();
  }

  @Test
  void aCompletionChangingASnapshotFieldIsRefused() {
    DelegateTask task =
        task(
            Map.of(
                "firstName",
                "Mallory",
                "lastName",
                "Simpson",
                "applicantEmail",
                "bart@example.com"));

    assertThatThrownBy(() -> IdentityValidationListener.checkSnapshot(task, "anyService", BINDINGS))
        .isInstanceOf(BadUserRequestException.class)
        .hasMessageContaining("firstName")
        .hasMessageContaining("registry record");
  }

  @Test
  void aSelfStartedCaseIsStillCheckedAgainstTheCallersAccount() {
    DelegateTask task = mock(DelegateTask.class);
    when(task.getVariable("firstName")).thenReturn("Mallory");
    IdentityService identityService = mock(IdentityService.class);
    when(identityService.getCurrentAuthentication()).thenReturn(new Authentication("bart", null));
    UserQuery query = mock(UserQuery.class, RETURNS_SELF);
    User bart = mock(User.class);
    when(bart.getFirstName()).thenReturn("Bart");
    when(query.singleResult()).thenReturn(bart);
    when(identityService.createUserQuery()).thenReturn(query);

    assertThatThrownBy(
            () ->
                IdentityValidationListener.checkCaller(
                    task,
                    "vehicleRegistration",
                    Map.of("firstName", IdentityFieldRegistry.Source.GIVEN_NAME),
                    identityService))
        .isInstanceOf(BadUserRequestException.class)
        .hasMessageContaining("your verified account");
  }

  private static DelegateTask task(Map<String, String> submitted) {
    DelegateTask task = mock(DelegateTask.class);
    when(task.getVariable("personSnapshot")).thenReturn(Spin.JSON(SNAPSHOT));
    submitted.forEach((name, value) -> when(task.getVariable(name)).thenReturn(value));
    return task;
  }
}
