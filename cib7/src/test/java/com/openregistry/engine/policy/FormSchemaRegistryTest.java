package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The generated value schemas match the variable policies, and a schema without its process or form
 * stops the start.
 */
class FormSchemaRegistryTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final FormSchemaRegistry formSchemaRegistry =
      new FormSchemaRegistry(new String[] {"classpath*:processes/*/schemas/*.json"});

  FormSchemaRegistryTest() throws Exception {}

  @Tag("pack")
  @Test
  void everySchemaBelongsToAPolicyForm() throws Exception {
    Map<String, VariablePolicy> policies =
        VariablePolicyRegistry.load("classpath*:processes/*/variable-policy.json");
    for (VariablePolicy policy : policies.values()) {
      assertEquals(
          !policy.start().isEmpty(),
          formSchemaRegistry.forStart(policy.processDefinitionKey()).isPresent(),
          policy.processDefinitionKey()
              + " needs a start schema exactly when its policy allows start variables");
      for (String form : policy.forms().keySet()) {
        assertTrue(
            formSchemaRegistry.forForm(policy.processDefinitionKey(), form).isPresent(),
            policy.processDefinitionKey() + "/" + form + " has no value schema");
      }
    }
  }

  // What each form accepts is tested by SubmissionExamplesTest.

  @Test
  void schemaWithoutProcessAndFormStopsStartup() {
    assertThrows(
        IllegalStateException.class,
        () -> FormSchemaRegistry.load("classpath*:authz/invalid-schemas/*.json"));
  }

  @Test
  void theEngineChecksItsOwnScopeAndTheFullSchemaStaysAvailable() throws Exception {
    FormSchemaRegistry formSchemaRegistry =
        new FormSchemaRegistry(new String[] {"classpath*:schemas-scope/ok/*.json"});
    com.fasterxml.jackson.databind.JsonNode engineOnly =
        new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"note\": \"x\"}");

    assertTrue(
        FormSchemaRegistry.violations(
                formSchemaRegistry.forForm("p", "f").orElseThrow(), engineOnly)
            .isEmpty());
    assertFalse(
        FormSchemaRegistry.violations(
                formSchemaRegistry.fullForm("p", "f").orElseThrow(), engineOnly)
            .isEmpty());
  }

  @Test
  void anUnknownScopeStopsStartup() {
    IllegalStateException e =
        assertThrows(
            IllegalStateException.class,
            () -> FormSchemaRegistry.load("classpath*:schemas-scope/bad/*.json"));
    assertTrue(e.getMessage().contains("unknown x-scope"), e.getMessage());
  }
}
