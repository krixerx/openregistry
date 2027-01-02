package com.openregistry.engine.records;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.openregistry.engine.StubDomainRegistry;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.Map;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The bean reads the calling case's own record with the registry token, and fails when there is
 * none.
 */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CaseRecordsTest {

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;
  @Autowired private CaseRecords caseRecords;

  @Value("${app.registry.token}")
  private String token;

  private DelegateExecution executionOf(ProcessInstance pi) {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn(pi.getId());
    when(execution.getProcessDefinitionId()).thenReturn(pi.getProcessDefinitionId());
    when(execution.getProcessEngineServices()).thenReturn(processEngine);
    return execution;
  }

  @Test
  void theStartWritesTheRecordAndTheBeanReadsTheCasesOwnRowWithTheEngineToken() {
    ProcessInstance pi =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey("businessRegistration", Map.of("initiator", "bart"));

    Map<String, Object> row = caseRecords.get(executionOf(pi));

    assertThat(row).containsEntry("caseId", pi.getId());
    assertThat(StubDomainRegistry.calls())
        .contains(
            "/rpc/update_business_applications " + pi.getId() + " Bearer " + token,
            "/rpc/get_business_applications " + pi.getId() + " Bearer " + token);
  }

  @Test
  void aCaseWithoutARecordFailsInsteadOfRenderingWithoutIt() {
    ProcessInstance pi =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey("businessRegistration", Map.of("initiator", "bart"));
    DelegateExecution other = executionOf(pi);
    when(other.getProcessInstanceId()).thenReturn("no-such-case");

    assertThatThrownBy(() -> caseRecords.get(other)).hasStackTraceContaining("answered 404");
  }

  @Test
  void aServiceWithoutACaseRecordAndANonExecutionAreRefused() {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("consentPartiesVariables")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("consent-parties-test")
          .addClasspathResource("consent-parties/consent-parties-test.bpmn")
          .deploy();
    }
    ProcessInstance withoutRecord =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey("consentPartiesVariables", Map.of("initiator", "bart"));

    assertThatThrownBy(() -> caseRecords.get(executionOf(withoutRecord)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("has no case record");
    assertThatThrownBy(() -> caseRecords.get(mock(VariableScope.class)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
