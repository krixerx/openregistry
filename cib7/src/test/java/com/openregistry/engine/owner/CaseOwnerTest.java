package com.openregistry.engine.owner;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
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
 * An assisted start by an administrator makes the person the case owner: {@code initiator}, the
 * per-case grants and the applicant task follow {@code onBehalfOf}, not the account that started
 * it.
 */
@SpringBootTest
@ActiveProfiles("test")
class CaseOwnerTest {

  /**
   * Starts through the Java API, past the REST filter that lets only an administrator set {@code
   * onBehalfOf} ({@code VariableWritePolicyFilterTest}); the group gives it the start grant.
   */
  private static final String SERVICE_ACCOUNT = "service-account-openregistry-business";

  private static final List<String> STARTER_GROUPS = List.of("applicant");

  private static final String PERSON = "person:42a69c2e-9756-4dda-92f1-801308eec169";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;

  private IdentityService identity;

  @BeforeEach
  void deploy() {
    identity = engine.getIdentityService();
    identity.clearAuthentication();
    if (engine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("authzTest")
            .count()
        == 0) {
      engine
          .getRepositoryService()
          .createDeployment()
          .name("authz-test")
          .addClasspathResource("authz/initiator-authz-test.bpmn")
          .deploy();
    }
  }

  @AfterEach
  void logout() {
    identity.clearAuthentication();
  }

  @Test
  void anAssistedStartForBartMakesBartTheInitiatorWithHisGrants() {
    String pi = startAs(SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", "bart"));

    assertThat(engine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo("bart");
    assertThat(instanceGrantees(pi)).containsExactly("bart");
    Task bartsTask =
        as(
            "bart",
            List.of("applicant"),
            () -> engine.getTaskService().createTaskQuery().processInstanceId(pi).singleResult());
    assertThat(bartsTask).isNotNull();
    assertThat(bartsTask.getAssignee()).isEqualTo("bart");
  }

  @Test
  void anAssistedStartForAPersonWithoutAccountGivesNoApplicantAGrant() {
    String pi = startAs(SERVICE_ACCOUNT, STARTER_GROUPS, Map.of("onBehalfOf", PERSON));

    assertThat(engine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo(PERSON);
    assertThat(instanceGrantees(pi)).containsExactly(PERSON);
    assertThat(
            engine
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
                () -> engine.getTaskService().createTaskQuery().processInstanceId(pi).count()))
        .isZero();
  }

  @Test
  void aStartWithoutOnBehalfOfKeepsTheStarterAsOwner() {
    String pi = startAs("bart", List.of("applicant"), Map.of());

    assertThat(engine.getRuntimeService().getVariable(pi, "initiator")).isEqualTo("bart");
    assertThat(instanceGrantees(pi)).containsExactly("bart");
  }

  private List<String> instanceGrantees(String pi) {
    return engine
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
        () -> engine.getRuntimeService().startProcessInstanceByKey("authzTest", variables).getId());
  }

  private <T> T as(String user, List<String> groups, Supplier<T> action) {
    identity.setAuthentication(user, groups);
    try {
      return action.get();
    } finally {
      identity.clearAuthentication();
    }
  }
}
