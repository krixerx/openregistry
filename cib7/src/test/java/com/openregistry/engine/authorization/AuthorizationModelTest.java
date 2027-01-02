package com.openregistry.engine.authorization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.cibseven.bpm.engine.AuthorizationException;
import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.authorization.Authorization;
import org.cibseven.bpm.engine.authorization.Resources;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * What each group may not do (docs/security.md rule 1), with the real grants. Users are set on the
 * engine directly, as the REST filter does.
 */
@SpringBootTest
@ActiveProfiles("test")
class AuthorizationModelTest {

  private static final List<String> APPLICANT = List.of("applicant");
  private static final List<String> CIVIL_SERVANT = List.of("civil-servant");

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  private IdentityService identityService;
  private RuntimeService runtimeService;
  private TaskService taskService;
  private HistoryService historyService;

  @BeforeEach
  void deploy() {
    identityService = processEngine.getIdentityService();
    runtimeService = processEngine.getRuntimeService();
    taskService = processEngine.getTaskService();
    historyService = processEngine.getHistoryService();
    identityService.clearAuthentication();
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("authzTest")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("authz-test")
          .addClasspathResource("authz/initiator-authz-test.bpmn")
          .deploy();
    }
  }

  @AfterEach
  void logout() {
    identityService.clearAuthentication();
  }

  @Test
  void historicInstancePermissionsAreEnabled() {
    ProcessEngineConfigurationImpl config =
        (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();
    assertTrue(config.isEnableHistoricInstancePermissions());
  }

  @Test
  void noApplicationGroupHoldsAWildcardTaskGrant() {
    // The user gets every resource; groups get none.
    assertEquals(
        0,
        processEngine
            .getAuthorizationService()
            .createAuthorizationQuery()
            .resourceType(Resources.TASK)
            .resourceId("*")
            .groupIdIn("applicant", "civil-servant")
            .count());
  }

  @Test
  void initiatorSeesOwnCaseAndOtherApplicantSeesNothing() {
    String pi = startAs("bart");
    Task bartTask =
        as(
            "bart",
            APPLICANT,
            () -> taskService.createTaskQuery().processInstanceId(pi).singleResult());
    assertNotNull(bartTask, "bart sees his own task");

    as(
        "bart",
        APPLICANT,
        () -> {
          assertEquals(
              1, runtimeService.createProcessInstanceQuery().processInstanceId(pi).count());
          assertEquals(
              1, historyService.createHistoricProcessInstanceQuery().processInstanceId(pi).count());
          assertTrue(
              historyService.createHistoricProcessInstanceQuery().startedBy("bart").count() >= 1);
          assertTrue(
              historyService.createHistoricVariableInstanceQuery().processInstanceId(pi).count()
                  > 0);
          assertTrue(
              historyService.createHistoricActivityInstanceQuery().processInstanceId(pi).count()
                  > 0);
          assertEquals(
              1, historyService.createHistoricTaskInstanceQuery().processInstanceId(pi).count());
          assertTrue(historyService.createHistoricDetailQuery().processInstanceId(pi).count() > 0);
          assertEquals("bart", taskService.getVariable(bartTask.getId(), "initiator"));
          return null;
        });

    as(
        "lisa",
        APPLICANT,
        () -> {
          assertEquals(
              0, historyService.createHistoricProcessInstanceQuery().startedBy("bart").count());
          assertEquals(
              0, runtimeService.createProcessInstanceQuery().processInstanceId(pi).count());
          assertEquals(0, taskService.createTaskQuery().processInstanceId(pi).count());
          assertEquals(
              0, historyService.createHistoricProcessInstanceQuery().processInstanceId(pi).count());
          assertEquals(
              0,
              historyService.createHistoricVariableInstanceQuery().processInstanceId(pi).count());
          assertEquals(
              0,
              historyService.createHistoricActivityInstanceQuery().processInstanceId(pi).count());
          assertEquals(
              0, historyService.createHistoricTaskInstanceQuery().processInstanceId(pi).count());
          assertEquals(0, historyService.createHistoricDetailQuery().processInstanceId(pi).count());
          assertThrows(AuthorizationException.class, () -> runtimeService.getVariables(pi));
          assertThrows(
              AuthorizationException.class, () -> taskService.getVariables(bartTask.getId()));
          assertThrows(
              AuthorizationException.class,
              () -> taskService.complete(bartTask.getId(), Map.of("x", 1)));
          assertThrows(
              AuthorizationException.class,
              () -> taskService.setAssignee(bartTask.getId(), "lisa"));
          return null;
        });
  }

  @Test
  void civilServantReadsEveryCaseButCannotWorkApplicantTask() {
    String pi = startAs("bart");
    Task bartTask =
        as(
            "bart",
            APPLICANT,
            () -> taskService.createTaskQuery().processInstanceId(pi).singleResult());

    as(
        "homer",
        CIVIL_SERVANT,
        () -> {
          assertEquals(
              1, runtimeService.createProcessInstanceQuery().processInstanceId(pi).count());
          assertEquals(1, taskService.createTaskQuery().processInstanceId(pi).count());
          assertTrue(
              historyService.createHistoricVariableInstanceQuery().processInstanceId(pi).count()
                  > 0);
          assertThrows(AuthorizationException.class, () -> taskService.complete(bartTask.getId()));
          assertThrows(
              AuthorizationException.class, () -> taskService.claim(bartTask.getId(), "homer"));
          return null;
        });
  }

  @Test
  void applicantCannotWorkReviewTaskButCivilServantCan() {
    String pi = startAs("bart");
    as(
        "bart",
        APPLICANT,
        () -> {
          taskService.complete(
              taskService.createTaskQuery().processInstanceId(pi).singleResult().getId());
          return null;
        });

    Task review =
        as(
            "bart",
            APPLICANT,
            () -> taskService.createTaskQuery().processInstanceId(pi).singleResult());
    assertNotNull(review, "the initiator can see the review step of their own case");
    assertEquals("Task_Review", review.getTaskDefinitionKey());

    as(
        "bart",
        APPLICANT,
        () -> {
          assertThrows(AuthorizationException.class, () -> taskService.complete(review.getId()));
          assertThrows(
              AuthorizationException.class, () -> taskService.claim(review.getId(), "bart"));
          assertThrows(
              AuthorizationException.class, () -> taskService.setAssignee(review.getId(), "bart"));
          return null;
        });
    as(
        "lisa",
        APPLICANT,
        () -> {
          assertEquals(0, taskService.createTaskQuery().taskId(review.getId()).count());
          return null;
        });

    as(
        "homer",
        CIVIL_SERVANT,
        () -> {
          taskService.setAssignee(review.getId(), "homer");
          taskService.complete(review.getId());
          return null;
        });
    assertEquals(0, runtimeService.createProcessInstanceQuery().processInstanceId(pi).count());
    as(
        "bart",
        APPLICANT,
        () -> {
          assertEquals(
              1,
              historyService
                  .createHistoricProcessInstanceQuery()
                  .processInstanceId(pi)
                  .finished()
                  .count(),
              "the initiator still sees the finished case");
          return null;
        });
  }

  @Test
  void startWithoutAuthenticatedUserCreatesNoUserGrant() {
    String pi =
        runtimeService.startProcessInstanceByKey("authzTest", Map.of("initiator", "bart")).getId();
    assertEquals(
        0,
        processEngine
            .getAuthorizationService()
            .createAuthorizationQuery()
            .resourceType(Resources.PROCESS_INSTANCE)
            .resourceId(pi)
            .authorizationType(Authorization.AUTH_TYPE_GRANT)
            .count());
  }

  private String startAs(String user) {
    ProcessInstance pi =
        as(user, APPLICANT, () -> runtimeService.startProcessInstanceByKey("authzTest"));
    return pi.getId();
  }

  private <T> T as(String user, List<String> groups, Supplier<T> action) {
    identityService.setAuthentication(user, groups);
    try {
      return action.get();
    } finally {
      identityService.clearAuthentication();
    }
  }
}
