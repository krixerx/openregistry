package com.openregistry.engine.pack;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.engine.RepoPaths;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The transient-output rule over the real BPMNs, and the shapes it must refuse. */
@Tag("pack")
class TransientOutputsTest {

  private static final String HEAD =
      "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
          + " xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\" id=\"D\" targetNamespace=\"x\">"
          + "<bpmn:process id=\"p\" isExecutable=\"true\">";
  private static final String TAIL = "</bpmn:process></bpmn:definitions>";

  private static final String RENDER =
      "<bpmn:serviceTask id=\"Task_Render\" %s><bpmn:extensionElements><camunda:connector>"
          + "<camunda:connectorId>http-connector</camunda:connectorId><camunda:inputOutput>"
          + "<camunda:outputParameter name=\"pdfBytes\">"
          + "${pdf.transientBytes(S(response).prop('base64').stringValue())}"
          + "</camunda:outputParameter></camunda:inputOutput></camunda:connector>"
          + "</bpmn:extensionElements></bpmn:serviceTask>";

  private static String store(String attributes) {
    return "<bpmn:serviceTask id=\"Task_Store\" "
        + attributes
        + "><bpmn:documentation>stores the pdf</bpmn:documentation><bpmn:extensionElements>"
        + "<camunda:connector><camunda:connectorId>http-connector</camunda:connectorId>"
        + "<camunda:inputOutput><camunda:inputParameter name=\"payload\">"
        + "${pdf.encode(pdfBytes)}</camunda:inputParameter></camunda:inputOutput>"
        + "</camunda:connector></bpmn:extensionElements></bpmn:serviceTask>";
  }

  private static String flow(String id, String from, String to) {
    return "<bpmn:sequenceFlow id=\""
        + id
        + "\" sourceRef=\""
        + from
        + "\" targetRef=\""
        + to
        + "\"/>";
  }

  private static List<String> check(
      String renderAttributes, String middle, String storeAttributes) {
    String between =
        middle == null
            ? flow("F1", "Task_Render", "Task_Store")
            : middle + flow("F1", "Task_Render", "Mid") + flow("F2", "Mid", "Task_Store");
    return TransientOutputs.problems(
        "fixture",
        HEAD + RENDER.formatted(renderAttributes) + between + store(storeAttributes) + TAIL,
        null);
  }

  @Test
  void everyServiceReadsItsTransientOutputsInTheTransactionThatMadeThem() throws Exception {
    List<String> problems = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(RepoPaths.ENGINE.resolve("processes"))) {
      for (Path bpmn : walk.filter(p -> p.toString().endsWith(".bpmn")).sorted().toList()) {
        problems.addAll(
            TransientOutputs.problems(bpmn.toString(), Files.readString(bpmn), RepoPaths.ENGINE));
      }
    }
    assertThat(problems).isEmpty();
  }

  @Test
  void theRealBusinessFlowIsRefusedOnceItsStoreTaskIsAsync() throws Exception {
    Path bpmn =
        RepoPaths.ENGINE.resolve("processes/business-registration/business-registration.bpmn");
    String xml =
        Files.readString(bpmn)
            .replace(
                "<bpmn:serviceTask id=\"Task_StoreFeeInvoicePdf\"",
                "<bpmn:serviceTask camunda:asyncBefore=\"true\" id=\"Task_StoreFeeInvoicePdf\"");

    assertThat(TransientOutputs.problems("mutated", xml, RepoPaths.ENGINE))
        .anySatisfy(p -> assertThat(p).contains("Task_StoreFeeInvoicePdf", "feeInvoicePdfBytes"));
  }

  @Test
  void aReaderRightAfterItsProducerPasses() {
    assertThat(check("camunda:asyncBefore=\"true\"", null, "")).isEmpty();
  }

  @Test
  void aReaderBehindAnAsyncBeforeIsRefused() {
    assertThat(check("", null, "camunda:asyncBefore=\"true\""))
        .singleElement()
        .asString()
        .contains("Task_Store", "pdfBytes", "Task_Render");
  }

  @Test
  void aProducerWithAnAsyncAfterIsRefused() {
    assertThat(check("camunda:asyncAfter=\"true\"", null, "")).hasSize(1);
  }

  @Test
  void aWaitStateBetweenProducerAndReaderIsRefused() {
    assertThat(check("", "<bpmn:receiveTask id=\"Mid\"/>", "")).hasSize(1);
    assertThat(check("", "<bpmn:userTask id=\"Mid\"/>", "")).hasSize(1);
  }

  @Test
  void anAsyncStepBetweenProducerAndReaderIsRefused() {
    assertThat(check("", "<bpmn:serviceTask id=\"Mid\" camunda:asyncAfter=\"true\"/>", ""))
        .hasSize(1);
  }

  @Test
  void aGatewayInBetweenPasses() {
    assertThat(check("", "<bpmn:exclusiveGateway id=\"Mid\"/>", "")).isEmpty();
  }

  @Test
  void aMentionInDocumentationIsNotARead() {
    String xml =
        HEAD
            + RENDER.formatted("")
            + "<bpmn:userTask id=\"Later\"><bpmn:documentation>pdfBytes was stored</bpmn:documentation>"
            + "</bpmn:userTask>"
            + flow("F1", "Task_Render", "Later")
            + TAIL;
    assertThat(TransientOutputs.problems("fixture", xml, null)).isEmpty();
  }
}
