package com.openregistry.engine.identity;

import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateTask;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.identity.UserQuery;
import org.cibseven.bpm.engine.impl.identity.Authentication;
import org.junit.jupiter.api.Test;

/** The completedBy listener writes the completing user's attributes, whatever was submitted. */
class CompletedByListenerTest {

  private static final Map<String, IdentityFieldRegistry.Source> BINDINGS = bindings();

  @Test
  void setsTheVariablesFromTheCompletingUser() {
    DelegateExecution execution = mock(DelegateExecution.class);
    IdentityService identity = identity("registrar1", user("registrar1", "Rosa", "Valdés"));
    CompletedByListener.apply(task(execution), BINDINGS, identity);
    verify(execution).setVariable("registrarName", "Rosa Valdés");
    verify(execution).setVariable("registrarEmail", "rosa@example.test");
    verify(execution).setVariable("registrarId", "registrar1");
  }

  /** Without a resolvable user nothing stale survives: names are cleared, a known id kept. */
  @Test
  void clearsTheVariablesWithoutAResolvableUser() {
    DelegateExecution execution = mock(DelegateExecution.class);
    CompletedByListener.apply(task(execution), BINDINGS, identity("ghost", null));
    verify(execution).setVariable("registrarName", "");
    verify(execution).setVariable("registrarEmail", "");
    verify(execution).setVariable("registrarId", "ghost");

    DelegateExecution anonymous = mock(DelegateExecution.class);
    CompletedByListener.apply(task(anonymous), BINDINGS, identity(null, null));
    verify(anonymous).setVariable("registrarName", "");
    verify(anonymous).setVariable("registrarId", "");
  }

  private static Map<String, IdentityFieldRegistry.Source> bindings() {
    Map<String, IdentityFieldRegistry.Source> map = new LinkedHashMap<>();
    map.put("registrarName", IdentityFieldRegistry.Source.FULL_NAME);
    map.put("registrarEmail", IdentityFieldRegistry.Source.EMAIL);
    map.put("registrarId", IdentityFieldRegistry.Source.USER_ID);
    return map;
  }

  private static DelegateTask task(DelegateExecution execution) {
    DelegateTask task = mock(DelegateTask.class);
    when(task.getExecution()).thenReturn(execution);
    when(task.getTaskDefinitionKey()).thenReturn("Task_Review");
    return task;
  }

  private static IdentityService identity(String userId, User user) {
    IdentityService identity = mock(IdentityService.class);
    when(identity.getCurrentAuthentication())
        .thenReturn(userId == null ? null : new Authentication(userId, null));
    UserQuery query = mock(UserQuery.class, RETURNS_SELF);
    when(query.singleResult()).thenReturn(user);
    when(identity.createUserQuery()).thenReturn(query);
    return identity;
  }

  private static User user(String id, String first, String last) {
    User user = mock(User.class);
    when(user.getId()).thenReturn(id);
    when(user.getFirstName()).thenReturn(first);
    when(user.getLastName()).thenReturn(last);
    when(user.getEmail()).thenReturn("rosa@example.test");
    return user;
  }
}
