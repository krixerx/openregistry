package com.openregistry.engine.history;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.OptimisticLockingException;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.variable.Variables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The engine removes an ended case's history one day after it ends, and keeps a running one's. */
@SpringBootTest
@ActiveProfiles("test")
class HistoryCleanupTest {

  private static final String BPMN =
      "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
          + " xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\" id=\"D\""
          + " targetNamespace=\"x\"><bpmn:process id=\"cleanupProbe\" isExecutable=\"true\""
          + " camunda:historyTimeToLive=\"P1D\"><bpmn:startEvent id=\"s\"/>"
          + "<bpmn:sequenceFlow id=\"f0\" sourceRef=\"s\" targetRef=\"d\"/>"
          + "<bpmn:businessRuleTask id=\"d\" camunda:decisionRef=\"cleanupProbeDecision\""
          + " camunda:decisionRefBinding=\"deployment\" camunda:resultVariable=\"answer\""
          + " camunda:mapDecisionResult=\"singleEntry\"/>"
          + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"d\" targetRef=\"t\"/>"
          + "<bpmn:userTask id=\"t\"/><bpmn:sequenceFlow id=\"f2\" sourceRef=\"t\" targetRef=\"e\"/>"
          + "<bpmn:endEvent id=\"e\"/></bpmn:process></bpmn:definitions>";

  private static final String DMN =
      "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
          + " xmlns:camunda=\"http://camunda.org/schema/1.0/dmn\" id=\"PD\" name=\"probe\""
          + " namespace=\"x\"><decision id=\"cleanupProbeDecision\" name=\"probe\""
          + " camunda:historyTimeToLive=\"P1D\"><decisionTable id=\"dt\">"
          + "<input id=\"i\"><inputExpression id=\"ie\" typeRef=\"string\"><text>note</text>"
          + "</inputExpression></input><output id=\"o\" name=\"answer\" typeRef=\"string\"/>"
          + "<rule id=\"r\"><inputEntry id=\"re\"><text></text></inputEntry>"
          + "<outputEntry id=\"ro\"><text>\"yes\"</text></outputEntry></rule>"
          + "</decisionTable></decision></definitions>";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  private String deploymentId;

  @BeforeEach
  void deploy() {
    deploymentId =
        processEngine
            .getRepositoryService()
            .createDeployment()
            .addString("cleanup-probe.bpmn", BPMN)
            .addString("cleanup-probe.dmn", DMN)
            .deploy()
            .getId();
  }

  @AfterEach
  void reset() {
    ClockUtil.reset();
    processEngine.getRepositoryService().deleteDeployment(deploymentId, true);
  }

  @Test
  void theEngineIsConfiguredForRemovalTimeCleanupAllDay() {
    ProcessEngineConfigurationImpl config =
        (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();
    assertThat(config.getHistoryCleanupStrategy()).isEqualTo("removalTimeBased");
    assertThat(config.getHistoryRemovalTimeStrategy()).isEqualTo("end");
    assertThat(config.getHistoryCleanupBatchWindowStartTime()).isEqualTo("00:00");
    assertThat(config.getHistoryCleanupBatchWindowEndTime()).isEqualTo("23:59");
  }

  @Test
  void aCaseEndedADayAgoIsRemovedAndACaseRunningForAMonthIsKept() {
    Instant start = Instant.now();
    ClockUtil.setCurrentTime(Date.from(start));
    ProcessInstance ended = startWithVariable();
    ProcessInstance running = startWithVariable();
    complete(ended);
    assertThat(decisions(ended)).isOne();
    long runningActivities = activities(running);
    long runningVariables = variables(running);
    assertThat(runningVariables).isPositive();
    assertThat(decisions(running)).isOne();

    runCleanupAt(start.plus(Duration.ofHours(25)));

    HistoryService historyService = processEngine.getHistoryService();
    assertThat(
            historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(ended.getId())
                .count())
        .isZero();
    assertThat(
            historyService
                .createHistoricTaskInstanceQuery()
                .processInstanceId(ended.getId())
                .count())
        .isZero();
    assertThat(activities(ended)).isZero();
    assertThat(variables(ended)).isZero();
    assertThat(decisions(ended)).isZero();

    runCleanupAt(start.plus(Duration.ofDays(30)));

    assertThat(
            historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(running.getId())
                .count())
        .isOne();
    assertThat(activities(running)).isEqualTo(runningActivities);
    assertThat(variables(running)).isEqualTo(runningVariables);
    assertThat(decisions(running)).isOne();
  }

  @Test
  void aCaseEndedLessThanADayAgoIsKept() {
    Instant start = Instant.now();
    ClockUtil.setCurrentTime(Date.from(start));
    ProcessInstance ended = startWithVariable();
    complete(ended);

    runCleanupAt(start.plus(Duration.ofHours(23)));

    assertThat(
            processEngine
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(ended.getId())
                .count())
        .isOne();
    assertThat(decisions(ended)).isOne();
  }

  private ProcessInstance startWithVariable() {
    return processEngine
        .getRuntimeService()
        .startProcessInstanceByKey(
            "cleanupProbe", Variables.createVariables().putValue("note", "x"));
  }

  private void complete(ProcessInstance instance) {
    processEngine
        .getTaskService()
        .complete(
            processEngine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());
  }

  private long activities(ProcessInstance instance) {
    return processEngine
        .getHistoryService()
        .createHistoricActivityInstanceQuery()
        .processInstanceId(instance.getId())
        .count();
  }

  private long variables(ProcessInstance instance) {
    return processEngine
        .getHistoryService()
        .createHistoricVariableInstanceQuery()
        .processInstanceId(instance.getId())
        .count();
  }

  private long decisions(ProcessInstance instance) {
    return processEngine
        .getHistoryService()
        .createHistoricDecisionInstanceQuery()
        .processInstanceId(instance.getId())
        .count();
  }

  /** A lost lock means the job executor has just run the same cleanup, so it is tried again. */
  private void runCleanupAt(Instant now) {
    ClockUtil.setCurrentTime(Date.from(now));
    String jobId = processEngine.getHistoryService().cleanUpHistoryAsync(true).getId();
    for (int attempt = 0; attempt < 5; attempt++) {
      try {
        processEngine.getManagementService().executeJob(jobId);
        return;
      } catch (OptimisticLockingException e) {
      }
    }
    throw new AssertionError("history cleanup never ran without a lock conflict");
  }
}
