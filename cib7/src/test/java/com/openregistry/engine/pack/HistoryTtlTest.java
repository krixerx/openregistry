package com.openregistry.engine.pack;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Negative tests for the pack check that pins the engine history TTL to one day. */
class HistoryTtlTest {

  private static String bpmn(String ttl) {
    return "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
        + " xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\" id=\"D\">"
        + "<bpmn:process id=\"p\" isExecutable=\"true\""
        + ttl
        + "/></bpmn:definitions>";
  }

  private static String dmn(String ttl) {
    return "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
        + " xmlns:camunda=\"http://camunda.org/schema/1.0/dmn\" id=\"D\" name=\"d\" namespace=\"x\">"
        + "<decision id=\"d\" name=\"d\""
        + ttl
        + "/></definitions>";
  }

  @Test
  void aOneDayTtlPasses() {
    assertThat(HistoryTtl.problems("ok.bpmn", bpmn(" camunda:historyTimeToLive=\"P1D\"")))
        .isEmpty();
    assertThat(HistoryTtl.problems("ok.dmn", dmn(" camunda:historyTimeToLive=\"P1D\""))).isEmpty();
  }

  @Test
  void aProcessWithThirtyDaysFailsAndNamesTheFile() {
    assertThat(HistoryTtl.problems("old.bpmn", bpmn(" camunda:historyTimeToLive=\"P30D\"")))
        .containsExactly("old.bpmn <process id=p>: historyTimeToLive is 'P30D', not P1D");
  }

  @Test
  void aDecisionWithThirtyDaysFails() {
    assertThat(HistoryTtl.problems("old.dmn", dmn(" camunda:historyTimeToLive=\"P30D\"")))
        .containsExactly("old.dmn <decision id=d>: historyTimeToLive is 'P30D', not P1D");
  }

  @Test
  void aMissingTtlFails() {
    assertThat(HistoryTtl.problems("none.bpmn", bpmn(""))).hasSize(1);
  }
}
