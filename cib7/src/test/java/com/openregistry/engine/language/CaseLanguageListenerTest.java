package com.openregistry.engine.language;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.runtime.Job;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Starts without an HTTP request get the default language ({@code en} here). */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class CaseLanguageListenerTest {

  private static final String KEY = "caseLanguageTest";
  private static final String TIMER_KEY = "caseLanguageTimerTest";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @BeforeEach
  void deploy() {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey(KEY)
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("case-language-test")
          .addClasspathResource("language/case-language-test.bpmn")
          .deploy();
    }
  }

  private RuntimeService runtime() {
    return processEngine.getRuntimeService();
  }

  private String language(String processInstanceId) {
    return (String) runtime().getVariable(processInstanceId, CaseLanguage.VARIABLE);
  }

  private Set<String> instanceIds() {
    return runtime().createProcessInstanceQuery().processDefinitionKey(TIMER_KEY).list().stream()
        .map(ProcessInstance::getId)
        .collect(Collectors.toCollection(HashSet::new));
  }

  @Test
  void startThroughTheApiWithoutARequestGetsTheDefault() {
    assertEquals("en", language(runtime().startProcessInstanceByKey(KEY).getId()));
  }

  @Test
  void messageStartGetsTheDefault() {
    ProcessInstance instance =
        runtime().createMessageCorrelation("caseLanguageTestStart").correlateStartMessage();
    assertEquals("en", language(instance.getId()));
  }

  @Test
  void timerStartGetsTheDefault() {
    Job timer =
        processEngine
            .getManagementService()
            .createJobQuery()
            .processDefinitionKey(TIMER_KEY)
            .timers()
            .singleResult();
    Set<String> before = instanceIds();
    processEngine.getManagementService().executeJob(timer.getId());
    Set<String> started = instanceIds();
    started.removeAll(before);
    assertEquals(1, started.size());
    assertEquals("en", language(started.iterator().next()));
  }

  @Test
  void aLanguageThePackOffersIsKeptAndAnyOtherReplaced() {
    String kept =
        runtime().startProcessInstanceByKey(KEY, Map.of(CaseLanguage.VARIABLE, "es")).getId();
    assertEquals("es", language(kept));
    String replaced =
        runtime().startProcessInstanceByKey(KEY, Map.of(CaseLanguage.VARIABLE, "fr")).getId();
    assertEquals("en", language(replaced));
  }
}
