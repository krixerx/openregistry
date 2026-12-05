package com.openregistry.engine.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.cibseven.bpm.engine.identity.User;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Identity fields come from the pack's variable policies, not from core code. */
class IdentityFieldRegistryTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final Path ENGINE = RepoPaths.ENGINE;

  /**
   * Every field a form definition marks {@code identity} is bound in its process's policy, so the
   * engine fills it from the account at start and re-checks it on completion (docs/security.md rule
   * 2). An unbound one would be a name the client writes as it likes.
   */
  @Tag("pack")
  @Test
  void everyIdentityFieldOfAFormIsBoundToTheAccount() throws IOException {
    Path forms = RepoPaths.FRONTEND_CONTENT.resolve("forms");
    List<String> problems = new ArrayList<>();
    try (Stream<Path> services = Files.list(ENGINE.resolve("processes"))) {
      for (Path service : services.filter(Files::isDirectory).sorted().toList()) {
        Path policyFile = service.resolve("variable-policy.json");
        if (!Files.exists(policyFile)) {
          continue;
        }
        JsonNode policy = JSON.readTree(policyFile.toFile());
        Map<String, ?> bound =
            IdentityFieldRegistry.bindingsFor(policy.path("processDefinitionKey").asText());
        for (String form : (Iterable<String>) () -> policy.path("forms").fieldNames()) {
          Path definition = forms.resolve(form + ".json");
          if (!Files.exists(definition)) {
            continue;
          }
          for (JsonNode field : JSON.readTree(definition.toFile()).path("fields")) {
            String name = field.path("name").asText();
            if (field.path("identity").asBoolean() && (bound == null || !bound.containsKey(name))) {
              problems.add(form + ": identity field " + name + " is not bound in the policy");
            }
          }
        }
      }
    }
    assertEquals(List.of(), problems);
    assertNull(IdentityFieldRegistry.bindingsFor("someOtherProcess"));
  }

  /** Only attributes the account holds can be a source; a reserved variable never can. */
  @Test
  void aPolicyWithAnUnknownSourceOrAReservedVariableIsRefused() throws Exception {
    for (String identity :
        new String[] {"{\"civilId\": \"personalCode\"}", "{\"initiator\": \"email\"}", "[]"}) {
      String policy = "{\"processDefinitionKey\": \"p\", \"identity\": " + identity + "}";
      assertThrows(
          IllegalStateException.class,
          () -> VariablePolicyRegistry.parse(JSON.readTree(policy), "test"),
          identity);
    }
  }

  /** fullName joins given and family name with one space, and is either alone when one is empty. */
  @Test
  void fullNameJoinsTheAccountsNames() throws IOException {
    assertEquals(
        "Rosa Valdés", IdentityFieldRegistry.Source.FULL_NAME.resolve(user(" Rosa ", "Valdés")));
    assertEquals("Rosa", IdentityFieldRegistry.Source.FULL_NAME.resolve(user("Rosa", null)));
    assertEquals("Valdés", IdentityFieldRegistry.Source.FULL_NAME.resolve(user("", "Valdés")));
    assertEquals("", IdentityFieldRegistry.Source.FULL_NAME.resolve(user(null, null)));
    assertEquals(
        IdentityFieldRegistry.Source.FULL_NAME,
        IdentityFieldRegistry.fromPolicies(
                List.of(
                    VariablePolicyRegistry.parse(
                        policy("\"identity\": {\"submittedBy\": \"fullName\"}"), "test")))
            .get("p")
            .get("submittedBy"));
  }

  /**
   * A completedBy variable is the engine's: a policy that also lets a client write it (on its own
   * form, another form or the start), binds it to an unknown form or an attribute other than
   * fullName, email or userId, or names a reserved or identity variable, is refused at load.
   */
  @Test
  void aCompletedByVariableAClientCouldWriteIsRefused() throws Exception {
    String forms =
        "\"start\": [\"note\"], \"forms\": {\"apply\": [\"note\"], \"review\": [\"decision\"]}";
    for (String completedBy :
        new String[] {
          "{\"review\": {\"decision\": \"fullName\"}}",
          "{\"review\": {\"note\": \"fullName\"}}",
          "{\"other-form\": {\"registrarName\": \"fullName\"}}",
          "{\"react:review\": {\"registrarName\": \"fullName\"}}",
          "{\"review\": {\"registrarName\": \"givenName\"}}",
          "{\"review\": {\"registrarName\": \"personalCode\"}}",
          "{\"review\": {\"initiator\": \"userId\"}}",
          "{\"review\": {\"submittedBy\": \"fullName\"}}",
          "{\"review\": [\"registrarName\"]}",
          "[]"
        }) {
      JsonNode policy =
          policy(
              forms
                  + ", \"identity\": {\"submittedBy\": \"fullName\"}, \"completedBy\": "
                  + completedBy);
      assertThrows(
          IllegalStateException.class,
          () -> VariablePolicyRegistry.parse(policy, "test"),
          completedBy);
    }
    VariablePolicyRegistry.parse(
        policy(forms + ", \"completedBy\": {\"review\": {\"registrarName\": \"fullName\"}}"),
        "test");
  }

  private static JsonNode policy(String body) throws IOException {
    return JSON.readTree("{\"processDefinitionKey\": \"p\", " + body + "}");
  }

  private static User user(String first, String last) {
    User user = mock(User.class);
    when(user.getFirstName()).thenReturn(first);
    when(user.getLastName()).thenReturn(last);
    return user;
  }
}
