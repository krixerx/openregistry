package com.openregistry.engine.consent;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** A co-signer's decision, carried by the message that ends their wait, steers the whole case. */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CoSigningMessageTest {

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;
  @Autowired private ProcessEngine processEngine;

  private String deployment;
  private String caseId;

  @BeforeEach
  void start() {
    deployment =
        processEngine
            .getRepositoryService()
            .createDeployment()
            .addClasspathResource("consent/co-signing-test.bpmn")
            .deploy()
            .getId();
    caseId =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey(
                "coSigningTest",
                Map.of("parties", List.of("p1", "p2"), "confirmations", "none", "rejected", false))
            .getId();
  }

  @AfterEach
  void remove() {
    processEngine.getRepositoryService().deleteDeployment(deployment, true);
  }

  private void sign(String partyId, Map<String, Object> variables) {
    processEngine
        .getRuntimeService()
        .createMessageCorrelation("CoSigningTestSignature")
        .processInstanceId(caseId)
        .localVariableEquals("partyId", partyId)
        .setVariables(variables)
        .correlateWithResult();
  }

  private long waitingAfterSignatures() {
    return processEngine.getTaskService().createTaskQuery().processInstanceId(caseId).count();
  }

  @Test
  void aRejectionEndsTheOtherWaitsAndIsStoredOnTheCase() {
    sign("p1", Map.of("rejected", true, "confirmations", "p1 rejected"));

    assertThat(waitingAfterSignatures()).isEqualTo(1);
    assertThat(processEngine.getRuntimeService().getVariableLocal(caseId, "rejected"))
        .isEqualTo(true);
    assertThat(processEngine.getRuntimeService().getVariableLocal(caseId, "confirmations"))
        .isEqualTo("p1 rejected");
  }

  @Test
  void theBackendsAccountSeesTheWaitAndMaySendTheDecisionAsJson() {
    assertThat(as("openregistry-business", this::waits)).isEqualTo(2);
    assertThat(as("applicant", this::waits)).isZero();

    as(
        "openregistry-business",
        () -> {
          sign("p1", Map.of("confirmations", SpinValues.jsonValue("{\"p1\":{}}").create()));
          return null;
        });

    assertThat(waits()).isEqualTo(1);
    assertThat(processEngine.getRuntimeService().getVariableLocal(caseId, "confirmations"))
        .hasToString("{\"p1\":{}}");
  }

  private long waits() {
    return processEngine
        .getRuntimeService()
        .createEventSubscriptionQuery()
        .processInstanceId(caseId)
        .eventType("message")
        .eventName("CoSigningTestSignature")
        .count();
  }

  private <T> T as(String group, Supplier<T> work) {
    processEngine.getIdentityService().setAuthentication("someone", List.of(group));
    try {
      return work.get();
    } finally {
      processEngine.getIdentityService().clearAuthentication();
    }
  }

  @Test
  void anApprovalLeavesTheOtherPartyWaiting() {
    sign("p1", Map.of("confirmations", "p1"));
    assertThat(waitingAfterSignatures()).isZero();

    sign("p2", Map.of("confirmations", "p1, p2"));
    assertThat(waitingAfterSignatures()).isEqualTo(1);
    assertThat(processEngine.getRuntimeService().getVariableLocal(caseId, "confirmations"))
        .isEqualTo("p1, p2");
  }
}
