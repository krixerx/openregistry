package com.openregistry.engine.history;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.time.Duration;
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
          + "<bpmn:sequenceFlow id=\"f1\" sourceRef=\"s\" targetRef=\"t\"/>"
          + "<bpmn:userTask id=\"t\"/><bpmn:sequenceFlow id=\"f2\" sourceRef=\"t\" targetRef=\"e\"/>"
          + "<bpmn:endEvent id=\"e\"/></bpmn:process></bpmn:definitions>";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine engine;

  private String deploymentId;

  @BeforeEach
  void deploy() {
    deploymentId =
        engine
            .getRepositoryService()
            .createDeployment()
            .addString("cleanup-probe.bpmn", BPMN)
            .deploy()
            .getId();
  }

  @AfterEach
  void reset() {
    ClockUtil.reset();
    engine.getRepositoryService().deleteDeployment(deploymentId, true);
  }

  @Test
  void theEngineIsConfiguredForRemovalTimeCleanupAllDay() {
    ProcessEngineConfigurationImpl config =
        (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
    assertThat(config.getHistoryCleanupStrategy()).isEqualTo("removalTimeBased");
    assertThat(config.getHistoryRemovalTimeStrategy()).isEqualTo("end");
    assertThat(config.getHistoryCleanupBatchWindowStartTime()).isEqualTo("00:00");
    assertThat(config.getHistoryCleanupBatchWindowEndTime()).isEqualTo("23:59");
  }

  @Test
  void aCaseEndedMoreThanADayAgoIsRemovedAndARunningCaseIsKept() {
    Date start = new Date();
    ClockUtil.setCurrentTime(start);
    ProcessInstance ended = startWithVariable();
    ProcessInstance running = startWithVariable();
    complete(ended);
    long runningActivities = activities(running);
    long runningVariables = variables(running);
    assertThat(runningVariables).isPositive();

    ClockUtil.setCurrentTime(Date.from(start.toInstant().plus(Duration.ofDays(30))));
    runCleanup();

    HistoryService history = engine.getHistoryService();
    assertThat(
            history.createHistoricProcessInstanceQuery().processInstanceId(ended.getId()).count())
        .isZero();
    assertThat(history.createHistoricTaskInstanceQuery().processInstanceId(ended.getId()).count())
        .isZero();
    assertThat(activities(ended)).isZero();
    assertThat(variables(ended)).isZero();
    assertThat(
            history.createHistoricProcessInstanceQuery().processInstanceId(running.getId()).count())
        .isOne();
    assertThat(activities(running)).isEqualTo(runningActivities);
    assertThat(variables(running)).isEqualTo(runningVariables);
  }

  private void complete(ProcessInstance instance) {
    engine
        .getTaskService()
        .complete(
            engine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());
  }

  private long activities(ProcessInstance instance) {
    return engine
        .getHistoryService()
        .createHistoricActivityInstanceQuery()
        .processInstanceId(instance.getId())
        .count();
  }

  private long variables(ProcessInstance instance) {
    return engine
        .getHistoryService()
        .createHistoricVariableInstanceQuery()
        .processInstanceId(instance.getId())
        .count();
  }

  @Test
  void aCaseEndedLessThanADayAgoIsKept() {
    Date start = new Date();
    ClockUtil.setCurrentTime(start);
    ProcessInstance ended = startWithVariable();
    engine
        .getTaskService()
        .complete(
            engine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(ended.getId())
                .singleResult()
                .getId());

    ClockUtil.setCurrentTime(Date.from(start.toInstant().plus(Duration.ofHours(23))));
    runCleanup();

    assertThat(
            engine
                .getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(ended.getId())
                .count())
        .isOne();
  }

  private ProcessInstance startWithVariable() {
    return engine
        .getRuntimeService()
        .startProcessInstanceByKey(
            "cleanupProbe", Variables.createVariables().putValue("note", "x"));
  }

  /**
   * The job executor runs too, and may take the same cleanup job: a lost lock means another run
   * committed the cleanup, so the job is run again rather than failing.
   */
  private void runCleanup() {
    String jobId = engine.getHistoryService().cleanUpHistoryAsync(true).getId();
    for (int attempt = 0; attempt < 5; attempt++) {
      try {
        engine.getManagementService().executeJob(jobId);
        return;
      } catch (OptimisticLockingException e) {
        // retried below
      }
    }
    throw new AssertionError("history cleanup never ran without a lock conflict");
  }
}
