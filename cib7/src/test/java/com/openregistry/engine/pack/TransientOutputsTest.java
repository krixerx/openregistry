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

/** Checks {@link TransientOutputs} on the real BPMN and on shapes it must refuse. */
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
  void theRealCertificateFlowsAreRefusedOnceTheirRenderTaskIsAsync() throws Exception {
    for (String[] service :
        new String[][] {
          {"vehicle-registration", "Task_GenerateCertificatePdf"},
          {"business-registration", "Task_GenerateBcardPdf"}
        }) {
      Path bpmn = RepoPaths.ENGINE.resolve("processes/" + service[0] + "/" + service[0] + ".bpmn");
      String xml =
          Files.readString(bpmn)
              .replace(
                  "<bpmn:serviceTask id=\"" + service[1] + "\"",
                  "<bpmn:serviceTask camunda:asyncBefore=\"true\" id=\"" + service[1] + "\"");

      assertThat(TransientOutputs.problems("mutated", xml, RepoPaths.ENGINE))
          .anySatisfy(p -> assertThat(p).contains(service[1], "certificateToken"));
    }
  }

  @Test
  void everyServiceKeepsItsCertificateTokenTransient() throws Exception {
    List<String> problems = new ArrayList<>();
    int tokens = 0;
    try (Stream<Path> walk = Files.walk(RepoPaths.ENGINE.resolve("processes"))) {
      for (Path bpmn : walk.filter(p -> p.toString().endsWith(".bpmn")).sorted().toList()) {
        String xml = Files.readString(bpmn);
        tokens += xml.contains("name=\"certificateToken\"") ? 1 : 0;
        problems.addAll(TransientOutputs.tokenProblems(bpmn.getFileName().toString(), xml));
      }
    }
    assertThat(problems).isEmpty();
    assertThat(tokens).isPositive();
  }

  @Test
  void aCertificateTokenThatWouldBeStoredIsRefused() {
    String read = "S(response).prop('token').stringValue()";
    assertThat(issue("certificateToken", "${pdf.transientName(" + read + ")}")).isEmpty();
    assertThat(issue("certificateNumber", "${S(response).prop('number').stringValue()}")).isEmpty();
    assertThat(issue("certificateToken", "${" + read + "}")).hasSize(1);
    assertThat(issue("certificateLink", "${frontendBaseUrl}/verify/${" + read + "}")).hasSize(1);
    assertThat(issue("registerAnswer", "${response}")).hasSize(1);
    assertThat(issue("copy", "${certificateToken}")).hasSize(1);
    assertThat(issue("certificateToken", "x${pdf.transientName(" + read + ")}")).hasSize(1);
    assertThat(issue("certificateToken", "${pdf.transientName(" + read + ").getValue()}"))
        .hasSize(1);
  }

  @Test
  void aTaskInputThatCopiesTheCertificateTokenIsRefused() {
    String input =
        "<camunda:inputOutput><camunda:inputParameter name=\"copy\">${certificateToken}"
            + "</camunda:inputParameter></camunda:inputOutput>";
    assertThat(TransientOutputs.tokenProblems("fixture", taskWith(input))).hasSize(1);
    assertThat(
            TransientOutputs.tokenProblems(
                "fixture", taskWith("<camunda:connector>" + input + "</camunda:connector>")))
        .isEmpty();
  }

  private static String taskWith(String extension) {
    return HEAD
        + "<bpmn:serviceTask id=\"Task_Any\"><bpmn:extensionElements>"
        + extension
        + "</bpmn:extensionElements></bpmn:serviceTask>"
        + TAIL;
  }

  private static List<String> issue(String output, String value) {
    String xml =
        HEAD
            + "<bpmn:serviceTask id=\"Task_IssueCertificate\"><bpmn:extensionElements>"
            + "<camunda:connector><camunda:inputOutput><camunda:inputParameter name=\"url\">"
            + "${registryBaseUrl}/rpc/issue_certificate</camunda:inputParameter>"
            + "<camunda:outputParameter name=\""
            + output
            + "\">"
            + value
            + "</camunda:outputParameter></camunda:inputOutput></camunda:connector>"
            + "</bpmn:extensionElements></bpmn:serviceTask>"
            + TAIL;
    return TransientOutputs.tokenProblems("fixture", xml);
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
