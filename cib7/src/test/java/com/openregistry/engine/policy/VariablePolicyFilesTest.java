package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Guards the generated {@code variable-policy.json} files against the BPMN they protect and the MCP
 * manifests generated from the same spec. No Spring context: these are file checks, so a new
 * service without a policy fails here before it fails closed at runtime.
 */
class VariablePolicyFilesTest {

  private static final Path PROCESSES = RepoPaths.PROCESSES;
  private static final Path SERVICE_SPECS = RepoPaths.SPECS;
  private static final ObjectMapper JSON = new ObjectMapper();

  private static final Pattern PROCESS = Pattern.compile("<bpmn:process\\s[^>]*id=\"([^\"]+)\"");
  private static final Pattern FORM_REF = Pattern.compile("camunda:formRef=\"([^\"]+)\"");
  private static final Pattern ASSIGNEE = Pattern.compile("camunda:assignee=\"([^\"]*)\"");
  private static final Pattern CANDIDATE_GROUPS =
      Pattern.compile("camunda:candidateGroups=\"([^\"]*)\"");
  private static final Pattern REVIEWER_GROUPS =
      Pattern.compile("(?m)^\\s+reviewer-groups: *(\\S.*)$");
  private static final Pattern USER_TASK =
      Pattern.compile("<bpmn:userTask\\s([^>]*)>", Pattern.DOTALL);
  private static final Pattern SYSTEM_OUTPUT =
      Pattern.compile("(?:resultVariable|camunda:outputParameter name)=\"([^\"]+)\"");
  private static final Pattern DMN_OUTPUT =
      Pattern.compile("<(?:dmn:)?output\\s[^>]*name=\"([^\"]+)\"");

  /** The pack's co-signing descriptors, beside its engine/ folder. */
  private static final Path CONSENT = RepoPaths.BACKEND.resolve("consent");

  /**
   * The co-signing state the backend's service account writes for a pack: every variable a consent
   * descriptor names except the parties list, which the applicant's form submits (docs/security.md
   * rule 3). Core-owned state (round, party, payment) is in {@link
   * VariablePolicyRegistry#NEVER_WRITABLE}, which the engine enforces at startup.
   */
  private static Set<String> consentOwned() throws IOException {
    Set<String> names = new TreeSet<>();
    if (!Files.isDirectory(CONSENT)) {
      return names;
    }
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    try (Stream<Path> files = Files.list(CONSENT)) {
      for (Path file : files.filter(p -> p.toString().endsWith(".yaml")).toList()) {
        Map<?, ?> descriptor = yaml.load(Files.readString(file));
        if (descriptor.get("variables") instanceof Map<?, ?> variables) {
          variables.forEach(
              (role, name) -> {
                if (!"parties".equals(role)) {
                  names.add(String.valueOf(name));
                }
              });
        }
      }
    }
    return names;
  }

  @Tag("pack")
  @Test
  void everyProcessAndFormRefHasAPolicyEntry() throws IOException {
    for (Path service : services()) {
      VariablePolicy policy = policy(service).orElse(null);
      if (policy == null) {
        fail(service.getFileName() + " has BPMN but no variable-policy.json");
      }
      Set<String> formIds = new TreeSet<>();
      for (Path bpmn : files(service, ".bpmn")) {
        String xml = Files.readString(bpmn);
        Matcher process = PROCESS.matcher(xml);
        while (process.find()) {
          assertEquals(
              process.group(1),
              policy.processDefinitionKey(),
              bpmn + ": policy is for a different process definition key");
        }
        Matcher formRef = FORM_REF.matcher(xml);
        while (formRef.find()) {
          formIds.add(formRef.group(1));
        }
      }
      assertEquals(
          formIds,
          new TreeSet<>(policy.forms().keySet()),
          service.getFileName() + ": policy forms must match the BPMN form refs exactly");
    }
  }

  @Tag("pack")
  @Test
  void noPolicyListsSystemOwnedOrEngineSetVariables() throws IOException {
    for (Path service : services()) {
      VariablePolicy policy = policy(service).orElseThrow();
      Set<String> forbidden = consentOwned();
      forbidden.addAll(VariablePolicyRegistry.NEVER_WRITABLE);
      for (Path bpmn : files(service, ".bpmn")) {
        collect(SYSTEM_OUTPUT, Files.readString(bpmn), forbidden);
      }
      for (Path dmn : files(service, ".dmn")) {
        collect(DMN_OUTPUT, Files.readString(dmn), forbidden);
      }
      Map<String, Set<String>> lists = new LinkedHashMap<>(policy.forms());
      lists.put("(start)", policy.start());
      lists.forEach(
          (form, names) -> {
            for (String name : names) {
              assertFalse(
                  forbidden.contains(name),
                  service.getFileName() + " " + form + ": '" + name + "' is system-owned");
            }
          });
    }
  }

  @Tag("pack")
  @Test
  void onlyReviewerFormsMayWriteADecision() throws IOException {
    for (Path service : services()) {
      VariablePolicy policy = policy(service).orElseThrow();
      Map<String, Boolean> applicantForm = new HashMap<>();
      for (Path bpmn : files(service, ".bpmn")) {
        Matcher task = USER_TASK.matcher(Files.readString(bpmn));
        while (task.find()) {
          Matcher formRef = FORM_REF.matcher(task.group(1));
          if (formRef.find()) {
            applicantForm.put(
                formRef.group(1), task.group(1).contains("camunda:assignee=\"${initiator}\""));
          }
        }
      }
      assertFalse(
          policy.start().contains("decision"), service.getFileName() + ": start sets decision");
      policy
          .forms()
          .forEach(
              (form, names) -> {
                if (applicantForm.getOrDefault(form, true)) {
                  assertFalse(
                      names.contains("decision"),
                      service.getFileName() + ": applicant form " + form + " writes decision");
                }
              });
    }
  }

  /** Who may take a task decides who may decide a case, so only declared reviewer groups may. */
  @Tag("pack")
  @Test
  void aTaskGoesToTheApplicantOrToAReviewerGroup() throws IOException {
    for (Path service : services()) {
      for (Path bpmn : files(service, ".bpmn")) {
        Matcher task = USER_TASK.matcher(Files.readString(bpmn));
        while (task.find()) {
          assertNull(audienceProblem(task.group(1), reviewerGroups()), bpmn + ": " + task.group(1));
        }
      }
    }
  }

  @Test
  void aTaskOfferedToAnyoneElseIsRefused() {
    Set<String> reviewers = Set.of("civil-servant");
    assertNull(audienceProblem("camunda:candidateGroups=\"civil-servant\"", reviewers));
    assertNull(audienceProblem("camunda:assignee=\"${initiator}\"", reviewers));
    for (String attributes :
        List.of(
            "camunda:candidateGroups=\"applicant\"",
            "camunda:candidateGroups=\"civil-servant, applicant\"",
            "camunda:candidateGroups=\"civil-servants\"",
            "camunda:candidateGroups=\"${group}\"",
            "camunda:candidateUsers=\"bart\"",
            "camunda:assignee=\"bart\"",
            "name=\"Nobody\"")) {
      assertNotNull(audienceProblem(attributes, reviewers), attributes);
    }
  }

  private static String audienceProblem(String taskAttributes, Set<String> reviewers) {
    if (taskAttributes.contains("camunda:candidateUsers")) {
      return "a task may not name candidate users";
    }
    Matcher assignee = ASSIGNEE.matcher(taskAttributes);
    boolean hasAssignee = assignee.find();
    if (hasAssignee && !assignee.group(1).equals("${initiator}")) {
      return "a task may only be assigned to ${initiator}";
    }
    Matcher groups = CANDIDATE_GROUPS.matcher(taskAttributes);
    if (!groups.find()) {
      return hasAssignee ? null : "a task needs an assignee or a reviewer group";
    }
    for (String group : groups.group(1).split(",")) {
      if (!reviewers.contains(group.trim())) {
        return "'" + group.trim() + "' is not one of the reviewer groups " + reviewers;
      }
    }
    return null;
  }

  /** The groups {@code app.business-account.reviewer-groups} declares. */
  private static Set<String> reviewerGroups() throws IOException {
    Matcher declared =
        REVIEWER_GROUPS.matcher(Files.readString(Path.of("src/main/resources/application.yaml")));
    assertTrue(declared.find(), "application.yaml declares no reviewer-groups");
    return Set.of(declared.group(1).trim().split("\\s*,\\s*"));
  }

  /**
   * Each form's policy equals what the MCP manifest offers plus what it declares as not offered
   * (fields only the portal form writes: identity fields it resubmits, a cleared banner text, parts
   * of the form the agent surface leaves out). A field offered but not writable makes complete_task
   * fail with 403; a writable field the manifest neither offers nor declares is an unreviewed open
   * write.
   */
  @Tag("pack")
  @Test
  void policiesMatchTheMcpManifests() throws IOException {
    for (Path service : services()) {
      VariablePolicy policy = policy(service).orElseThrow();
      Path manifestFile =
          SERVICE_SPECS.resolve(service.getFileName()).resolve("build/mcp-service.json");
      assertTrue(Files.exists(manifestFile), manifestFile + " missing");
      JsonNode manifest = JSON.readTree(manifestFile.toFile());

      assertEquals(
          policy.start(),
          union(manifest.path("start")),
          service.getFileName() + ": start policy must equal the MCP start fields and notOffered");

      for (JsonNode task : manifest.path("userTasks")) {
        String form = task.path("formId").asText();
        Set<String> offered = fieldNames(task.path("fields"));
        for (JsonNode name : task.path("notOffered")) {
          assertFalse(
              offered.contains(name.asText()),
              service.getFileName()
                  + " "
                  + form
                  + ": '"
                  + name.asText()
                  + "' is both offered and not");
        }
        Map<String, Object> described = descriptorForm(service, form);
        if (described != null) {
          assertEquals(
              union(task),
              new TreeSet<>(listed(described, "record", "identity", "engine")),
              service.getFileName()
                  + " "
                  + form
                  + ": the MCP fields plus notOffered must equal the form descriptor's lists");
          assertEquals(
              new TreeSet<>(listed(described, "engine")),
              new TreeSet<>(policy.form(form).orElse(Set.of())),
              service.getFileName()
                  + " "
                  + form
                  + ": the engine policy must equal the descriptor's engine fields");
          continue;
        }
        assertEquals(
            union(task),
            new TreeSet<>(policy.form(form).orElse(Set.of())),
            service.getFileName()
                + " "
                + form
                + ": policy must equal the MCP fields plus the manifest's notOffered");
      }
    }
  }

  /** The form's entry in the backend's form descriptor, or null when the service has none. */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> descriptorForm(Path service, String form) throws IOException {
    Path file = RepoPaths.BACKEND.resolve("forms").resolve(service.getFileName() + ".yaml");
    if (!Files.exists(file)) {
      return null;
    }
    Map<String, Object> root =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file));
    Object forms = root.get("forms");
    return forms instanceof Map<?, ?> m ? (Map<String, Object>) m.get(form) : null;
  }

  private static Set<String> listed(Map<String, Object> form, String... lists) {
    Set<String> names = new TreeSet<>();
    for (String list : lists) {
      if (form.get(list) instanceof List<?> items) {
        items.forEach(i -> names.add(String.valueOf(i)));
      }
    }
    return names;
  }

  private static Set<String> union(JsonNode part) {
    Set<String> names = fieldNames(part.path("fields"));
    part.path("notOffered").forEach(n -> names.add(n.asText()));
    return names;
  }

  @Test
  void registryRefusesReservedNames() {
    for (String reserved :
        List.of(
            "patchbayBaseUrl",
            "backendBaseUrl",
            "registryBaseUrl",
            "frontendBaseUrl",
            "pdf",
            "initiator",
            "consentRound",
            "partyId",
            "paymentReceived",
            "paidAmount")) {
      JsonNode policy =
          JSON.createObjectNode()
              .put("processDefinitionKey", "x")
              .set("start", JSON.createArrayNode().add(reserved));
      assertThrows(
          IllegalStateException.class,
          () -> VariablePolicyRegistry.parse(policy, "test"),
          reserved);
    }
  }

  @Test
  void registryWithoutPolicyAllowsNothing() {
    VariablePolicyRegistry registry = new VariablePolicyRegistry(Map.of());
    assertTrue(registry.forProcess("someNewService").isEmpty());
  }

  private static Set<String> fieldNames(JsonNode fields) {
    Set<String> names = new TreeSet<>();
    fields.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static void collect(Pattern pattern, String text, Set<String> into) {
    Matcher m = pattern.matcher(text);
    while (m.find()) {
      into.add(m.group(1));
    }
  }

  private static List<Path> services() throws IOException {
    try (Stream<Path> dirs = Files.list(PROCESSES)) {
      List<Path> services = dirs.filter(Files::isDirectory).sorted().toList();
      assertFalse(services.isEmpty(), "no services under " + PROCESSES.toAbsolutePath());
      return services;
    }
  }

  private static List<Path> files(Path service, String suffix) throws IOException {
    try (Stream<Path> files = Files.list(service)) {
      return files.filter(f -> f.getFileName().toString().endsWith(suffix)).sorted().toList();
    }
  }

  private static Optional<VariablePolicy> policy(Path service) throws IOException {
    Path file = service.resolve("variable-policy.json");
    if (!Files.exists(file)) {
      return Optional.empty();
    }
    return Optional.of(VariablePolicyRegistry.parse(JSON.readTree(file.toFile()), file.toString()));
  }
}
