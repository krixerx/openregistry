package com.openregistry.engine.owner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.cibseven.bpm.engine.AuthorizationException;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.authorization.Authorization;
import org.cibseven.bpm.engine.authorization.Resources;
import org.cibseven.bpm.engine.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * In an assisted start the initiator, the grants and the applicant task follow {@code onBehalfOf},
 * not the account that started the case.
 */
@SpringBootTest
@ActiveProfiles("test")
class CaseOwnerTest {

  /** Starts through the Java API, past the REST filter; its group gives the right to start. */
  private static final String SERVICE_ACCOUNT = "service-account-openregistry-business";

  private static final List<String> STARTER_GROUPS = List.of("applicant");

  private static final String PERSON = "person:42a69c2e-9756-4dda-92f1-801308eec169";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  private IdentityService identityService;

  @BeforeEach
  void deploy() {
    identityService = processEngine.getIdentityService();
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
  void anAssistedStartForBartMakesBartTheInitiatorWithHisGrants() {
    String pi = startAs(SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", "bart"));

    assertThat(processEngine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo("bart");
    assertThat(instanceGrantees(pi)).containsExactly("bart");
    Task bartsTask =
        as(
            "bart",
            List.of("applicant"),
            () ->
                processEngine
                    .getTaskService()
                    .createTaskQuery()
                    .processInstanceId(pi)
                    .singleResult());
    assertThat(bartsTask).isNotNull();
    assertThat(bartsTask.getAssignee()).isEqualTo("bart");
  }

  @Test
  void anAssistedStartForAPersonWithoutAccountGivesNoApplicantAGrant() {
    String pi = startAs(SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", PERSON));

    assertThat(processEngine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo(PERSON);
    assertThat(instanceGrantees(pi)).containsExactly(PERSON);
    assertThat(
            processEngine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(pi)
                .singleResult()
                .getAssignee())
        .isEqualTo(PERSON);
    assertThat(
            as(
                "bart",
                List.of("applicant"),
                () ->
                    processEngine.getTaskService().createTaskQuery().processInstanceId(pi).count()))
        .isZero();
  }

  @Test
  void aStartWithoutOnBehalfOfKeepsTheStarterAsOwner() {
    String pi = startAs("bart", List.of("applicant"), Map.of());

    assertThat(processEngine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo("bart");
    assertThat(instanceGrantees(pi)).containsExactly("bart");
  }

  @Test
  void aCivilServantCanReadAndFillTheApplicantTaskOfAnAssistedCase() {
    String pi =
        startAs(
            SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", PERSON, "assistedBy", "homer"));

    Task task =
        as(
            "homer",
            List.of("civil-servant"),
            () ->
                processEngine
                    .getTaskService()
                    .createTaskQuery()
                    .processInstanceId(pi)
                    .singleResult());
    assertThat(task).isNotNull();
    assertThat(task.getAssignee()).isEqualTo(PERSON);
    as(
        "homer",
        List.of("civil-servant"),
        () -> {
          processEngine.getTaskService().setVariable(task.getId(), "note", "filled by homer");
          return null;
        });
    assertThat(processEngine.getTaskService().getVariable(task.getId(), "note"))
        .isEqualTo("filled by homer");
  }

  @Test
  void aCivilServantCompletesTheApplicantTaskOfAnAssistedCase() {
    String pi = assistedStart();
    String taskId = applicantTask(pi).getId();

    as(
        "homer",
        List.of("civil-servant"),
        () -> {
          processEngine.getTaskService().complete(taskId);
          return null;
        });

    assertThat(
            processEngine.getTaskService().createTaskQuery().processInstanceId(pi).singleResult())
        .extracting(Task::getTaskDefinitionKey)
        .isEqualTo("Task_Review");
  }

  @Test
  void aCivilServantCannotTakeTheApplicantTaskOfAnAssistedCase() {
    String taskId = applicantTask(assistedStart()).getId();

    assertThatThrownBy(
            () ->
                as(
                    "homer",
                    List.of("civil-servant"),
                    () -> {
                      processEngine.getTaskService().setAssignee(taskId, "homer");
                      return null;
                    }))
        .isInstanceOf(ProcessEngineException.class)
        .hasMessageContaining("stays with its owner");
    assertThat(
            processEngine
                .getTaskService()
                .createTaskQuery()
                .taskId(taskId)
                .singleResult()
                .getAssignee())
        .isEqualTo(PERSON);
  }

  @Test
  void theOwnersTaskMovesToTheirAccountOnceTheInitiatorDoes() {
    String pi = assistedStart();
    String taskId = applicantTask(pi).getId();

    processEngine.getRuntimeService().setVariable(pi, "initiator", "bart");
    processEngine.getTaskService().setAssignee(taskId, "bart");

    assertThat(applicantTask(pi).getAssignee()).isEqualTo("bart");
  }

  @Test
  void aRecreatedApplicantTaskIsRoutedToCivilServantsAgain() {
    String pi = assistedStart();
    processEngine.getTaskService().complete(applicantTask(pi).getId());

    processEngine
        .getRuntimeService()
        .createProcessInstanceModification(pi)
        .cancelAllForActivity("Task_Review")
        .startBeforeActivity("Task_Applicant")
        .execute();

    Task again = applicantTask(pi);
    assertThat(again.getAssignee()).isEqualTo(PERSON);
    assertThat(processEngine.getTaskService().getIdentityLinksForTask(again.getId()))
        .anyMatch(link -> "civil-servant".equals(link.getGroupId()));
  }

  private String assistedStart() {
    return startAs(
        SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", PERSON, "assistedBy", "homer"));
  }

  private Task applicantTask(String pi) {
    return processEngine
        .getTaskService()
        .createTaskQuery()
        .processInstanceId(pi)
        .taskDefinitionKey("Task_Applicant")
        .singleResult();
  }

  /** They may read every task, but filling one needs a grant on it. */
  @Test
  void aCivilServantCannotFillTheApplicantTaskOfASelfStartedCase() {
    String pi = startAs("bart", List.of("applicant"), Map.of());
    String taskId =
        processEngine
            .getTaskService()
            .createTaskQuery()
            .processInstanceId(pi)
            .singleResult()
            .getId();

    assertThatThrownBy(
            () ->
                as(
                    "homer",
                    List.of("civil-servant"),
                    () -> {
                      processEngine.getTaskService().setVariable(taskId, "note", "filled by homer");
                      return null;
                    }))
        .isInstanceOf(AuthorizationException.class)
        .hasMessageContaining("homer")
        .hasMessageContaining("UPDATE");
    assertThat(processEngine.getTaskService().getIdentityLinksForTask(taskId))
        .noneMatch(link -> "civil-servant".equals(link.getGroupId()));
  }

  private List<String> instanceGrantees(String pi) {
    return processEngine
        .getAuthorizationService()
        .createAuthorizationQuery()
        .resourceType(Resources.PROCESS_INSTANCE)
        .resourceId(pi)
        .authorizationType(Authorization.AUTH_TYPE_GRANT)
        .list()
        .stream()
        .map(Authorization::getUserId)
        .toList();
  }

  private String startAs(String user, List<String> groups, Map<String, Object> variables) {
    return as(
        user,
        groups,
        () ->
            processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("authzTest", variables)
                .getId());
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
