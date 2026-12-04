package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Negative tests for the multi-instance rule of the flow patterns (platform API 3.2). */
class BpmnPatternsTest {

  private static final String HEAD =
      "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
          + " xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\" id=\"D\" targetNamespace=\"x\">"
          + "<bpmn:process id=\"p\" isExecutable=\"true\">";
  private static final String TAIL = "</bpmn:process></bpmn:definitions>";
  private static final String LOOP =
      "<bpmn:multiInstanceLoopCharacteristics isSequential=\"true\""
          + " camunda:collection=\"${items.elements()}\" camunda:elementVariable=\"item\"/>";

  private static String connector(String output) {
    return "<bpmn:serviceTask id=\"Task_Render\"><bpmn:extensionElements><camunda:connector>"
        + "<camunda:connectorId>http-connector</camunda:connectorId><camunda:inputOutput>"
        + "<camunda:inputParameter name=\"url\">x</camunda:inputParameter>"
        + "<camunda:outputParameter name=\""
        + output
        + "\">${statusCode}</camunda:outputParameter>"
        + "</camunda:inputOutput></camunda:connector></bpmn:extensionElements></bpmn:serviceTask>";
  }

  @Test
  void theFixtureAndAPlainSubprocessPass() throws Exception {
    Path fixture =
        Path.of(BpmnPatternsTest.class.getResource("/flow-patterns/flow-patterns.bpmn").toURI());
    assertEquals(List.of(), BpmnPatterns.problems("fixture", Files.readString(fixture)));
  }

  @Test
  void aMultiInstanceTaskIsRefused() {
    String bpmn =
        HEAD
            + connector("docBytes")
                .replace("<bpmn:extensionElements>", LOOP + "<bpmn:extensionElements>")
            + TAIL;
    List<String> problems = BpmnPatterns.problems("bad", bpmn);
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("multi-instance task"), problems.toString());
  }

  @Test
  void aConnectorOutputThatIsNotLocalToEachInstanceIsRefused() {
    String inner = "<bpmn:startEvent id=\"s\"/>" + connector("docBytes");
    String notLocal =
        HEAD + "<bpmn:subProcess id=\"Sub\">" + LOOP + inner + "</bpmn:subProcess>" + TAIL;
    List<String> problems = BpmnPatterns.problems("bad", notLocal);
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("'docBytes'"), problems.toString());

    String local =
        HEAD
            + "<bpmn:subProcess id=\"Sub\"><bpmn:extensionElements><camunda:inputOutput>"
            + "<camunda:inputParameter name=\"docBytes\"/></camunda:inputOutput>"
            + "</bpmn:extensionElements>"
            + LOOP
            + inner
            + "</bpmn:subProcess>"
            + TAIL;
    assertEquals(List.of(), BpmnPatterns.problems("ok", local));
  }
}
