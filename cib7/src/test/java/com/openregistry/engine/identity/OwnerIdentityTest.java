package com.openregistry.engine.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.impl.persistence.entity.UserEntity;
import org.cibseven.spin.Spin;
import org.junit.jupiter.api.Test;

/** The person of the snapshot in an assisted case, else the owner's account. */
class OwnerIdentityTest {

  private final OwnerIdentity ownerIdentity = new OwnerIdentity();

  @Test
  void anAssistedCaseTakesThePersonFromTheSnapshotAndNeverTheAccount() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("personSnapshot"))
        .thenReturn(
            Spin.JSON(
                "{\"givenName\":\"Lisa\",\"familyName\":\"Simpson\",\"contacts\":["
                    + "{\"kind\":\"email\",\"value\":\"lisa@example.com\",\"primary\":true}]}"));

    assertThat(ownerIdentity.of(execution))
        .containsExactly(
            Map.entry("givenName", "Lisa"),
            Map.entry("familyName", "Simpson"),
            Map.entry("email", "lisa@example.com"));
    verify(execution, never()).getProcessEngineServices();
  }

  @Test
  void aSelfStartedCaseTakesTheInitiatorsAccountAndLeavesOutWhatItLacks() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("initiator")).thenReturn("bart");
    UserEntity bart = new UserEntity("bart");
    bart.setFirstName("Bart");
    bart.setLastName(" ");
    bart.setEmail("bart@example.com");
    org.cibseven.bpm.engine.ProcessEngineServices services =
        mock(org.cibseven.bpm.engine.ProcessEngineServices.class, RETURNS_DEEP_STUBS);
    when(execution.getProcessEngineServices()).thenReturn(services);
    when(services.getIdentityService().createUserQuery().userId("bart").singleResult())
        .thenReturn(bart);

    assertThat(ownerIdentity.of(execution))
        .containsExactly(Map.entry("givenName", "Bart"), Map.entry("email", "bart@example.com"));
  }

  @Test
  void anOwnerWithoutAnAccountGivesAnEmptyMap() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getVariable("onBehalfOf")).thenReturn("person:abc");

    assertThat(ownerIdentity.of(execution)).isEmpty();
  }
}
