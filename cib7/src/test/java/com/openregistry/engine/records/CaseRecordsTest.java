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
 * The records bean against the stub registry: it reads the calling case's own record with the
 * engine's registry token, and fails rather than render a document without its application.
 */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CaseRecordsTest {

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;
  @Autowired private CaseRecords records;

  @Value("${app.registry.token}")
  private String token;

  private DelegateExecution executionOf(ProcessInstance pi) {
    DelegateExecution execution = mock(DelegateExecution.class);
    when(execution.getProcessInstanceId()).thenReturn(pi.getId());
    when(execution.getProcessDefinitionId()).thenReturn(pi.getProcessDefinitionId());
    when(execution.getProcessEngineServices()).thenReturn(engine);
    return execution;
  }

  @Test
  void theStartWritesTheRecordAndTheBeanReadsTheCasesOwnRowWithTheEngineToken() {
    ProcessInstance pi =
        engine
            .getRuntimeService()
            .startProcessInstanceByKey("businessRegistration", Map.of("initiator", "bart"));

    Map<String, Object> row = records.get(executionOf(pi));

    assertThat(row).containsEntry("caseId", pi.getId());
    assertThat(StubDomainRegistry.calls())
        .contains(
            "/rpc/update_business_applications " + pi.getId() + " Bearer " + token,
            "/rpc/get_business_applications " + pi.getId() + " Bearer " + token);
  }

  @Test
  void aCaseWithoutARecordFailsInsteadOfRenderingWithoutIt() {
    ProcessInstance pi =
        engine
            .getRuntimeService()
            .startProcessInstanceByKey("businessRegistration", Map.of("initiator", "bart"));
    DelegateExecution other = executionOf(pi);
    when(other.getProcessInstanceId()).thenReturn("no-such-case");

    assertThatThrownBy(() -> records.get(other)).hasStackTraceContaining("answered 404");
  }

  @Test
  void aServiceWithoutACaseRecordAndANonExecutionAreRefused() {
    if (engine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("consentPartiesVariables")
            .count()
        == 0) {
      engine
          .getRepositoryService()
          .createDeployment()
          .name("consent-parties-test")
          .addClasspathResource("consent-parties/consent-parties-test.bpmn")
          .deploy();
    }
    ProcessInstance withoutRecord =
        engine
            .getRuntimeService()
            .startProcessInstanceByKey("consentPartiesVariables", Map.of("initiator", "bart"));

    assertThatThrownBy(() -> records.get(executionOf(withoutRecord)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("has no case record");
    assertThatThrownBy(() -> records.get(mock(VariableScope.class)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
