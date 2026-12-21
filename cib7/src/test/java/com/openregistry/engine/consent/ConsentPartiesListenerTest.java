package com.openregistry.engine.consent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.task.Task;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Consent state is server-owned (docs/security.md rule 3): whatever tokens, party ids,
 * confirmations or flags the applicant's client submits, the complete listener on the submit task
 * replaces them. Runs against the real deployed vehicle and business BPMN, and a fixture whose
 * parties live in a variable.
 */
// Job execution off: the case parks at the async tracking-email task, so no connector fires.
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@ActiveProfiles("test")
class ConsentPartiesListenerTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final long FORGED_ROUND = 99_999_999_999_999L;

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @Test
  void aVariablePartiesSubmitIgnoresClientSentTokensPartyIdsAndConfirmations() throws Exception {
    deployFixture();
    String pi = startAndSubmit("consentPartiesVariables", clientVariables());
    RuntimeService runtime = processEngine.getRuntimeService();

    JsonNode owners = MAPPER.readTree(runtime.getVariable(pi, "additionalOwners").toString());
    assertEquals(2, owners.size(), "the entry without an email is dropped");
    assertEquals("p1", owners.get(0).path("partyId").asText());
    assertEquals("Olga Omanik", owners.get(0).path("name").asText());
    assertEquals("olga@example.com", owners.get(0).path("email").asText());
    assertEquals("p2", owners.get(1).path("partyId").asText());
    for (JsonNode owner : owners) {
      assertEquals(3, owner.size(), "only partyId, name and email survive: " + owner);
      assertFalse(owner.has("token"));
    }

    JsonNode confirmations =
        MAPPER.readTree(runtime.getVariable(pi, "ownerConfirmations").toString());
    assertEquals(1, confirmations.size(), "client-sent approvals are discarded: " + confirmations);
    assertEquals("approved", confirmations.path("applicant").path("status").asText());

    Object round = runtime.getVariable(pi, "consentRound");
    assertTrue(round instanceof Long, "consentRound is a server-written Long");
    assertNotEquals(FORGED_ROUND, round);
    assertEquals(false, runtime.getVariable(pi, "rejectedByOwner"));
    assertEquals(false, runtime.getVariable(pi, "sentToProcess"));
    assertFalse(runtime.getVariables(pi).containsKey("applicantToken"));
  }

  @Test
  void businessSubmitLeavesThePartiesToTheRecordAndStillResetsTheConsentState() throws Exception {
    Map<String, Object> vars = new HashMap<>();
    vars.put("sendBackReason", "");
    vars.put("pendingAoaDocument", null);
    String pi = startAndSubmit("businessRegistration", vars);

    RuntimeService runtime = processEngine.getRuntimeService();
    JsonNode signatures = MAPPER.readTree(runtime.getVariable(pi, "founderSignatures").toString());
    assertEquals(List.of("applicant"), fieldNames(signatures));
    assertTrue(runtime.getVariable(pi, "consentRound") instanceof Long);
    assertEquals(false, runtime.getVariable(pi, "rejectedByFounder"));
    assertEquals(false, runtime.getVariable(pi, "sentToRegister"));
    // The parties' ids are loaded from the record by the facts task, not written here.
    assertFalse(runtime.getVariables(pi).containsKey("additionalFounders"));
  }

  @Test
  void vehicleSubmitLeavesThePartiesToTheRecordAndStillResetsTheConsentState() throws Exception {
    Map<String, Object> vars = new HashMap<>();
    vars.put("sendBackReason", "");
    vars.put("pendingIdDocument", null);
    String pi = startAndSubmit("vehicleRegistration", vars);

    RuntimeService runtime = processEngine.getRuntimeService();
    JsonNode confirmations =
        MAPPER.readTree(runtime.getVariable(pi, "ownerConfirmations").toString());
    assertEquals(List.of("applicant"), fieldNames(confirmations));
    assertTrue(runtime.getVariable(pi, "consentRound") instanceof Long);
    assertEquals(false, runtime.getVariable(pi, "rejectedByOwner"));
    assertEquals(false, runtime.getVariable(pi, "sentToProcess"));
    assertFalse(runtime.getVariables(pi).containsKey("additionalOwners"));
  }

  @Test
  void vehicleRecordSubmitReplacesClientForgedConsentState() {
    String pi = startAndSubmit("vehicleRegistration", clientVariables());

    assertConsentStateReset(pi, "ownerConfirmations", "rejectedByOwner", "sentToProcess");
  }

  @Test
  void businessRecordSubmitReplacesClientForgedConsentState() {
    Map<String, Object> vars = new HashMap<>();
    vars.put("applicantToken", "client-chosen-token");
    vars.put("founderSignatures", "{\"p1\":{\"status\":\"approved\"}}");
    vars.put("rejectedByFounder", true);
    vars.put("sentToRegister", true);
    vars.put("consentRound", FORGED_ROUND);
    String pi = startAndSubmit("businessRegistration", vars);

    assertConsentStateReset(pi, "founderSignatures", "rejectedByFounder", "sentToRegister");
  }

  private void assertConsentStateReset(
      String pi, String confirmationsVariable, String rejectedVariable, String sentVariable) {
    RuntimeService runtime = processEngine.getRuntimeService();
    JsonNode confirmations;
    try {
      confirmations = MAPPER.readTree(runtime.getVariable(pi, confirmationsVariable).toString());
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
    assertEquals(List.of("applicant"), fieldNames(confirmations));
    Object round = runtime.getVariable(pi, "consentRound");
    assertTrue(round instanceof Long, "consentRound is a server-written Long");
    assertNotEquals(FORGED_ROUND, round);
    assertEquals(false, runtime.getVariable(pi, rejectedVariable));
    assertEquals(false, runtime.getVariable(pi, sentVariable));
    assertFalse(runtime.getVariables(pi).containsKey("applicantToken"));
  }

  @Test
  void sanitizeAcceptsEveryShapeAClientCanSend() {
    String json = "[{\"name\":\" A \",\"email\":\"a@x.ee\",\"token\":\"t\"},{\"name\":5}]";
    assertEquals(1, ConsentPartiesListener.sanitize(json).size());
    assertEquals(
        1, ConsentPartiesListener.sanitize(List.of(Map.of("name", "A", "email", "a@x.ee"))).size());
    assertEquals(0, ConsentPartiesListener.sanitize("not json").size());
    assertEquals(0, ConsentPartiesListener.sanitize(null).size());
    assertEquals(0, ConsentPartiesListener.sanitize("{\"name\":\"A\"}").size());
  }

  private String startAndSubmit(String processKey, Map<String, Object> variables) {
    String pi =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey(processKey, Map.of("initiator", "bart"))
            .getId();
    Task task =
        processEngine.getTaskService().createTaskQuery().processInstanceId(pi).singleResult();
    processEngine.getTaskService().complete(task.getId(), variables);
    return pi;
  }

  private void deployFixture() {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("consentPartiesVariables")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("consent-parties-test")
          .addClasspathResource("consent-parties/consent-parties-test.bpmn")
          .deploy();
    }
  }

  private static Map<String, Object> clientVariables() {
    Map<String, Object> vars = new HashMap<>();
    vars.put("applicantToken", "client-chosen-token");
    vars.put(
        "additionalOwners",
        "[{\"name\":\"Olga Omanik\",\"email\":\"olga@example.com\",\"token\":\"t1\","
            + "\"partyId\":\"applicant\",\"isAdmin\":true},"
            + "{\"name\":\"Mari\",\"email\":\"mari@example.com\",\"partyId\":\"p9\"},"
            + "{\"name\":\"No Email\"}]");
    vars.put(
        "ownerConfirmations",
        "{\"t1\":{\"status\":\"approved\"},\"p1\":{\"status\":\"approved\"},"
            + "\"p2\":{\"status\":\"approved\"}}");
    vars.put("rejectedByOwner", true);
    vars.put("sentToProcess", true);
    vars.put("consentRound", FORGED_ROUND);
    return vars;
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new java.util.ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }
}
