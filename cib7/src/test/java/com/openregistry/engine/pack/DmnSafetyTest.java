package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Negative tests for the pack check on DMN (platform API 3.2): plain FEEL only. */
class DmnSafetyTest {

  private static String literal(String attributes, String text) {
    return "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\" id=\"D\" name=\"d\""
        + " namespace=\"x\"><decision id=\"d\" name=\"d\"><variable id=\"v\" name=\"out\"/>"
        + "<literalExpression id=\"l\""
        + attributes
        + "><text><![CDATA["
        + text
        + "]]></text></literalExpression></decision></definitions>";
  }

  @Test
  void plainFeelPasses() {
    assertEquals(
        List.of(),
        DmnSafety.problems(
            "ok.dmn",
            literal(
                "",
                "string(date and time(deliveryDate + \"T\" + deliveryTime + \":00\")"
                    + " + duration(\"PT72H\"))")));
    assertEquals(
        List.of(), DmnSafety.problems("ok.dmn", literal(" expressionLanguage=\"feel\"", "1 + 1")));
  }

  @Test
  void externalFunctionsJavaAndOtherLanguagesAreRefused() {
    for (String dmn :
        List.of(
            literal(
                "",
                "{f: function(x) external {java: {class: \"java.lang.System\","
                    + " method signature: \"exit(int)\"}}, r: f(1)}.r"),
            literal("", "{f: function() EXTERNAL {}}"),
            literal(" expressionLanguage=\"juel\"", "execution.processInstanceId"),
            literal(" expressionLanguage=\"javascript\"", "1"),
            literal("", "${execution.getClass().forName('java.lang.Runtime')}"),
            literal("", "x.getClass()"),
            literal("", "#{x}"),
            literal("", "\"java.lang.Runtime\""),
            literal("", "x")
                .replace("namespace=\"x\"", "namespace=\"x\" expressionLanguage=\"juel\""))) {
      assertTrue(!DmnSafety.problems("bad.dmn", dmn).isEmpty(), dmn);
    }
  }
}
