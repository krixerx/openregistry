package com.openregistry.engine.casehistory;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.Test;

/** Which name a starting case gets, and that naming never stops a start. */
class CaseNameListenerTest {

  private final CaseHistoryEventHandler handler = mock(CaseHistoryEventHandler.class);

  private static DelegateExecution root() {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn("case-1");
    return execution;
  }

  @Test
  void theOwnersGivenAndFamilyNameNameTheCase() {
    new CaseNameListener(handler, e -> Map.of("givenName", " Bart", "familyName", "Simpson "))
        .notify(root());

    verify(handler).named("case-1", "Bart Simpson");
  }

  @Test
  void aGivenNameAloneStillNamesTheCase() {
    new CaseNameListener(handler, e -> Map.of("givenName", "Bart")).notify(root());

    verify(handler).named("case-1", "Bart");
  }

  @Test
  void anOwnerWithoutANameLeavesTheCaseUnnamed() {
    new CaseNameListener(handler, e -> Map.of("email", "bart@example.org")).notify(root());

    verify(handler, never()).named(anyString(), anyString());
  }

  @Test
  void aFailedLookupLeavesTheCaseUnnamedAndLetsItStart() {
    new CaseNameListener(
            handler,
            e -> {
              throw new IllegalStateException("Keycloak down");
            })
        .notify(root());

    verify(handler, never()).named(anyString(), anyString());
  }

  @Test
  void aCalledProcessIsNotNamedSeparately() {
    DelegateExecution called = root();
    DelegateExecution parent = mock(DelegateExecution.class);
    when(called.getSuperExecution()).thenReturn(parent);

    new CaseNameListener(handler, e -> Map.of("givenName", "Bart")).notify(called);

    verify(handler, never()).named(anyString(), anyString());
  }
}
