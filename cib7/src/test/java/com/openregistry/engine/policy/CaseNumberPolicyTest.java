package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The optional {@code caseNumber} policy section (platform API 3.2) and its closed shape. */
class CaseNumberPolicyTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static VariablePolicy parse(String caseNumber) throws Exception {
    String body = caseNumber == null ? "" : ", \"caseNumber\": " + caseNumber;
    return VariablePolicyRegistry.parse(
        JSON.readTree("{\"processDefinitionKey\": \"p\", \"start\": []" + body + "}"), "test");
  }

  @Test
  void caseNumberIsOptionalAndFormatsWithZeroPadding() throws Exception {
    assertNull(parse(null).caseNumber());
    VariablePolicy.CaseNumber format = parse("{\"prefix\": \"ER\", \"width\": 6}").caseNumber();
    assertEquals("ER000042", format.format(42));
    assertEquals("ER1234567", format.format(1234567));
  }

  @Test
  void anythingOutsideTheShapeIsRefused() {
    for (String bad :
        new String[] {
          "\"ER\"",
          "{\"prefix\": \"er\", \"width\": 6}",
          "{\"prefix\": \"ER'; drop\", \"width\": 6}",
          "{\"prefix\": \"ER\", \"width\": 0}",
          "{\"prefix\": \"ER\", \"width\": 13}",
          "{\"prefix\": \"ER\", \"width\": \"6\"}",
          "{\"prefix\": \"ER\"}",
          "{\"prefix\": \"ER\", \"width\": 6, \"start\": 100}"
        }) {
      assertThrows(IllegalStateException.class, () -> parse(bad), bad);
    }
  }

  @Test
  void noPolicyMayListTheCaseNumberVariable() {
    assertThrows(
        IllegalStateException.class,
        () ->
            VariablePolicyRegistry.parse(
                JSON.readTree("{\"processDefinitionKey\": \"p\", \"start\": [\"caseNumber\"]}"),
                "test"));
  }
}
