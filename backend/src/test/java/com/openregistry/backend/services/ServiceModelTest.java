package com.openregistry.backend.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.backend.services.ServiceModel.Flow;
import com.openregistry.backend.services.ServiceModel.Step;
import org.junit.jupiter.api.Test;

/** The flow read out of a BPMN: steps and flows kept, everything else left behind. */
class ServiceModelTest {

  private static final String XML =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
          xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
          xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI" id="Defs">
        <bpmn:process id="testCases" name="Test cases" isExecutable="true">
          <bpmn:startEvent id="Start" name="Applied"/>
          <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="Review"/>
          <bpmn:userTask id="Review" name="Review" camunda:candidateGroups="civil-servant"/>
          <bpmn:sequenceFlow id="F2" sourceRef="Review" targetRef="Gate"/>
          <bpmn:exclusiveGateway id="Gate" default="F4"/>
          <bpmn:sequenceFlow id="F3" sourceRef="Gate" targetRef="Sub">
            <bpmn:conditionExpression>${approved}</bpmn:conditionExpression>
          </bpmn:sequenceFlow>
          <bpmn:sequenceFlow id="F4" sourceRef="Gate" targetRef="Review"/>
          <bpmn:subProcess id="Sub" name="Issue">
            <bpmn:serviceTask id="Send" name="Send" camunda:expression="${backendBaseUrl}"/>
          </bpmn:subProcess>
          <bpmn:sequenceFlow id="F5" sourceRef="Sub" targetRef="End"/>
          <bpmn:endEvent id="End" name="Done"/>
        </bpmn:process>
        <bpmndi:BPMNDiagram id="Diagram"/>
      </bpmn:definitions>
      """;

  @Test
  void theModelHoldsTheStepsAndFlowsOnly() {
    ServiceModel model = ServiceModel.parse("testCases", XML);

    assertThat(model.name()).isEqualTo("Test cases");
    assertThat(model.steps())
        .containsExactly(
            new Step("Start", "Applied", "startEvent", null, null),
            new Step("Review", "Review", "userTask", null, null),
            new Step("Gate", null, "exclusiveGateway", null, "Review"),
            new Step("Sub", "Issue", "subProcess", null, null),
            new Step("Send", "Send", "serviceTask", "Sub", null),
            new Step("End", "Done", "endEvent", null, null));
    assertThat(model.flows())
        .containsExactly(
            new Flow("Start", "Review"),
            new Flow("Review", "Gate"),
            new Flow("Gate", "Sub"),
            new Flow("Gate", "Review"),
            new Flow("Sub", "End"));
    assertThat(model.toString())
        .doesNotContain("backendBaseUrl", "approved", "civil-servant", "Diagram");
  }

  @Test
  void aDoctypeIsRefused() {
    String hostile =
        "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
            + "<x>&e;</x>";

    assertThatThrownBy(() -> ServiceModel.parse("x", hostile))
        .isInstanceOf(IllegalStateException.class);
  }
}
