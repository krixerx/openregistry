package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.RepoPaths;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.openregistry.engine.policy.VariablePolicy;
import com.openregistry.engine.policy.VariablePolicyRegistry;
import freemarker.cache.ClassTemplateLoader;
import freemarker.template.Configuration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.repository.Deployment;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * Engine-side checks that hold for every service, whatever it does: the rules for {@code
 * processes/}, {@code templates/} and {@code documents/} (docs/service-files.md). Checks of each
 * service's own behaviour stay in the other tests.
 */
@Tag("pack")
@SpringBootTest
@ActiveProfiles("test")
class PackConformanceTest {

  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";

  private static final Path PACK = RepoPaths.ENGINE;

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Core classes a service's BPMN may name (a {@code camunda:class} or a listener {@code class}).
   * Everything else a service does is data.
   */
  private static final Set<String> RELEASED_CLASSES =
      Set.of(
          // Builds the co-signing parties on the task that collects them (docs/security.md rule 3).
          "com.openregistry.engine.consent.ConsentPartiesListener");

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  private static List<Path> files(Path dir, String suffix) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> walk = Files.walk(dir)) {
      return walk.filter(p -> p.toString().endsWith(suffix)).sorted().toList();
    }
  }

  /**
   * Each {@code processes/<service>/} folder is one engine deployment named after it, holding all
   * its BPMN, DMN and form files: {@code decisionRefBinding="deployment"} and {@code
   * formRefBinding="deployment"} need the decisions and forms beside the process.
   */
  @Test
  void everyServiceFolderIsOneDeploymentWithAllItsFiles() throws IOException {
    RepositoryService repository = processEngine.getRepositoryService();
    List<Path> services;
    try (Stream<Path> dirs = Files.list(PACK.resolve("processes"))) {
      services = dirs.filter(Files::isDirectory).sorted().toList();
    }
    assertFalse(services.isEmpty(), "the pack has no processes/<service>/ folder");
    for (Path service : services) {
      String name = service.getFileName().toString();
      Deployment deployment =
          repository
              .createDeploymentQuery()
              .deploymentName(name)
              .orderByDeploymentTime()
              .desc()
              .list()
              .get(0);
      Set<String> deployed =
          new TreeSet<>(repository.getDeploymentResourceNames(deployment.getId()));
      Set<String> expected = new TreeSet<>();
      for (Path file : files(service, "")) {
        String fileName = file.getFileName().toString();
        if (fileName.endsWith(".bpmn") || fileName.endsWith(".dmn") || fileName.endsWith(".form")) {
          expected.add("processes/" + name + "/" + fileName);
        }
      }
      assertTrue(
          deployed.containsAll(expected),
          name + ": deployment holds " + deployed + ", the folder " + expected);
    }
    assertEquals(
        0,
        repository.createDeploymentQuery().deploymentName("SpringAutoDeployment").count(),
        "the starter's single-bundle auto-deploy must be off");
  }

  /**
   * Every user task names its Camunda form by a deployment-bound {@code camunda:formRef}, never by
   * a {@code camunda:formKey}, and the form is a {@code .form} of the same folder whose {@code id}
   * is its file name: the engine deploys a missing or misnamed form without a word
   * (process-artifacts P1).
   */
  @Test
  void userTasksNameAFormOfTheirOwnFolder() throws Exception {
    List<String> problems = new ArrayList<>();
    for (Path bpmn : files(PACK.resolve("processes"), ".bpmn")) {
      Path folder = bpmn.getParent();
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      NodeList tasks =
          factory
              .newDocumentBuilder()
              .parse(bpmn.toFile())
              .getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "userTask");
      for (int i = 0; i < tasks.getLength(); i++) {
        Element task = (Element) tasks.item(i);
        String where = bpmn.getFileName() + " " + task.getAttribute("id");
        if (task.hasAttributeNS(CAMUNDA, "formKey")) {
          problems.add(where + ": uses camunda:formKey");
        }
        String ref = task.getAttributeNS(CAMUNDA, "formRef");
        if (ref.isEmpty()) {
          problems.add(where + ": has no camunda:formRef");
          continue;
        }
        if (!"deployment".equals(task.getAttributeNS(CAMUNDA, "formRefBinding"))) {
          problems.add(where + ": formRefBinding is not deployment");
        }
        Path form = folder.resolve(ref + ".form");
        if (!Files.exists(form)) {
          problems.add(where + ": no " + ref + ".form beside it");
        } else if (!ref.equals(JSON.readTree(form.toFile()).path("id").asText())) {
          problems.add(where + ": " + ref + ".form has another id");
        }
      }
    }
    assertEquals(List.of(), problems);
  }

  /**
   * A pack is data: its BPMN may name only the core classes released for packs, and its scripts are
   * FreeMarker payload templates loaded by resource. No Java delegate or expression of its own, no
   * script task, no inline script (docs/service-files.md, what a pack cannot do).
   */
  @Test
  void bpmnUsesOnlyReleasedCoreClassesAndTemplateScripts() throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    for (Path bpmn : files(PACK.resolve("processes"), ".bpmn")) {
      NodeList all =
          factory.newDocumentBuilder().parse(bpmn.toFile()).getElementsByTagNameNS("*", "*");
      for (int i = 0; i < all.getLength(); i++) {
        Element element = (Element) all.item(i);
        String where = bpmn.getFileName() + " <" + element.getTagName() + ">";
        assertFalse("scriptTask".equals(element.getLocalName()), where + ": no script tasks");
        for (String attribute : List.of("delegateExpression", "expression")) {
          assertFalse(
              element.hasAttributeNS(CAMUNDA, attribute) || isListenerWith(element, attribute),
              where + " uses camunda:" + attribute + "; a pack may not run its own code");
        }
        String className =
            element.hasAttributeNS(CAMUNDA, "class")
                ? element.getAttributeNS(CAMUNDA, "class")
                : isListenerWith(element, "class") ? element.getAttribute("class") : null;
        if (className != null) {
          assertTrue(
              RELEASED_CLASSES.contains(className),
              where + " names " + className + ", which is not released for packs");
        }
        if ("script".equals(element.getLocalName()) && CAMUNDA.equals(element.getNamespaceURI())) {
          assertEquals("freemarker", element.getAttribute("scriptFormat"), where);
          assertFalse(element.getAttribute("resource").isEmpty(), where + ": inline script");
        }
      }
    }
  }

  /**
   * A loop over a list is a multi-instance subprocess whose connector outputs are local to each
   * instance, never a multi-instance service task (platform API 3.2, {@link BpmnPatterns}).
   */
  @Test
  void loopsAreSubprocessesWithLocalOutputs() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path bpmn : files(PACK.resolve("processes"), ".bpmn")) {
      problems.addAll(BpmnPatterns.problems(bpmn.getFileName().toString(), Files.readString(bpmn)));
    }
    assertEquals(List.of(), problems);
  }

  /**
   * A pack's DMN is plain FEEL (platform API 3.2, {@link DmnSafety}): no other expression language,
   * no FEEL {@code external} function, no Java names.
   */
  @Test
  void decisionsArePlainFeel() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path dmn : files(PACK.resolve("processes"), ".dmn")) {
      problems.addAll(DmnSafety.problems(dmn.getFileName().toString(), Files.readString(dmn)));
    }
    assertEquals(List.of(), problems);
  }

  /** The engine keeps an ended case's history one day ({@link HistoryTtl}). */
  @Test
  void everyProcessAndDecisionKeepsEngineHistoryOneDay() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path file : files(PACK.resolve("processes"), "")) {
      String name = file.getFileName().toString();
      if (name.endsWith(".bpmn") || name.endsWith(".dmn")) {
        problems.addAll(HistoryTtl.problems(name, Files.readString(file)));
      }
    }
    assertEquals(List.of(), problems);
  }

  /**
   * The engine's FEEL refuses an external function (a Java method call) whatever the pack check
   * says: a DMN that reaches the engine without the check still cannot call Java.
   */
  @Test
  void theEngineRefusesFeelExternalFunctions() {
    String dmn =
        "<definitions xmlns=\"https://www.omg.org/spec/DMN/20191111/MODEL/\""
            + " xmlns:camunda=\"http://camunda.org/schema/1.0/dmn\" id=\"D_ExternalTest\""
            + " name=\"external\" namespace=\"http://camunda.org/schema/1.0/dmn\">"
            + "<decision id=\"feel-external-test\" name=\"external\""
            + " camunda:historyTimeToLive=\"P1D\"><variable id=\"V\" name=\"out\" typeRef=\"string\"/>"
            + "<literalExpression id=\"L\"><text>{f: function(name) external {java: {class:"
            + " \"java.lang.System\", method signature: \"getProperty(java.lang.String)\"}},"
            + " r: f(\"user.dir\")}.r</text></literalExpression></decision></definitions>";
    processEngine
        .getRepositoryService()
        .createDeployment()
        .name("feel-external-test")
        .addString("feel-external-test.dmn", dmn)
        .deploy();
    RuntimeException refused =
        assertThrows(
            RuntimeException.class,
            () ->
                processEngine
                    .getDecisionService()
                    .evaluateDecisionByKey("feel-external-test")
                    .evaluate());
    Throwable cause = refused;
    while (cause.getCause() != null) {
      cause = cause.getCause();
    }
    assertTrue(
        String.valueOf(cause.getMessage()).contains("External functions are disabled"),
        String.valueOf(cause.getMessage()));
  }

  private static boolean isListenerWith(Element element, String attribute) {
    return CAMUNDA.equals(element.getNamespaceURI())
        && element.getLocalName().endsWith("Listener")
        && element.hasAttribute(attribute);
  }

  /**
   * A tiered fee is computed from a case variable, so that variable must be one the engine sets (a
   * connector output in the fee's process), never one a client may write: otherwise an applicant
   * could choose their own fee (docs/security.md rule 4). The fee rules live in the pack's backend
   * part; the policies and the BPMN in its engine part.
   */
  @Test
  void feeTiersOnlyReadVariablesTheEngineSets() throws Exception {
    Path payment = RepoPaths.BACKEND.resolve("payment");
    Map<String, VariablePolicy> policies =
        VariablePolicyRegistry.load(VariablePolicyRegistry.DEFAULT_LOCATION);
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    assertFalse(files(payment, ".yaml").isEmpty(), "no fee rules under " + payment);
    for (Path rule : files(payment, ".yaml")) {
      Map<?, ?> root = yaml.load(Files.readString(rule));
      String process = String.valueOf(root.get("process"));
      VariablePolicy policy = policies.get(process);
      assertTrue(policy != null, rule.getFileName() + ": no service has process " + process);
      if (!(root.get("amount") instanceof Map<?, ?> amount
          && amount.get("tiers") instanceof Map<?, ?> tiers)) {
        continue;
      }
      String variable = String.valueOf(tiers.get("variable"));
      Set<String> writable = new TreeSet<>(policy.start());
      policy.forms().values().forEach(writable::addAll);
      writable.addAll(policy.identity().keySet());
      assertFalse(
          writable.contains(variable),
          rule.getFileName() + ": the fee depends on " + variable + ", which a client may write");
      String bpmn = "";
      try (Stream<Path> dirs = Files.list(PACK.resolve("processes"))) {
        for (Path dir : dirs.toList()) {
          for (Path file : files(dir, ".bpmn")) {
            String xml = Files.readString(file);
            if (xml.contains("id=\"" + process + "\"")) {
              bpmn = xml;
            }
          }
        }
      }
      assertTrue(
          bpmn.contains("<camunda:outputParameter name=\"" + variable + "\">"),
          rule.getFileName() + ": " + variable + " is no connector output of " + process);
    }
  }

  /**
   * Every document category a payload template files under is one the pack declares in {@code
   * backend/documents.json}, or the core's {@code generated-certificate}; otherwise the backend
   * refuses the call and the case stops with an incident.
   */
  @Test
  void templatesFileOnlyDeclaredCategories() throws Exception {
    Path declaration = RepoPaths.BACKEND.resolve("documents.json");
    Set<String> declared = new TreeSet<>(Set.of("generated-certificate"));
    Map<?, ?> root =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(declaration));
    declared.addAll(
        ((Map<?, ?>) root.get("categories")).keySet().stream().map(String::valueOf).toList());
    java.util.regex.Pattern category =
        java.util.regex.Pattern.compile("\"category\"\\s*:\\s*\"([^\"]+)\"");
    for (Path template : files(PACK.resolve("templates"), ".ftl")) {
      java.util.regex.Matcher m = category.matcher(Files.readString(template));
      while (m.find()) {
        assertTrue(
            declared.contains(m.group(1)),
            template.getFileName() + " files under undeclared category " + m.group(1));
      }
    }
  }

  /** Every connector payload template compiles (FreeMarker syntax), as the engine loads it. */
  @Test
  void everyPayloadTemplateCompiles() throws IOException {
    Configuration config = new Configuration(Configuration.VERSION_2_3_29);
    config.setTemplateLoader(new ClassTemplateLoader(PackConformanceTest.class, "/templates"));
    for (Path template : files(PACK.resolve("templates"), ".ftl")) {
      config.getTemplate(template.getFileName().toString());
    }
  }

  /**
   * Every document compiles in the {@code documents} bean's settings: {@code .ftlh} with HTML
   * auto-escaping, where a leftover {@code ?html} is an error, and the shared layouts resolve.
   */
  @Test
  void everyDocumentCompiles() throws IOException {
    Configuration config = new Configuration(Configuration.VERSION_2_3_35);
    config.setTemplateLoader(new ClassTemplateLoader(PackConformanceTest.class, "/documents"));
    config.setRecognizeStandardFileExtensions(true);
    Path documents = PACK.resolve("documents");
    for (Path document : files(documents, "")) {
      String name = documents.relativize(document).toString().replace('\\', '/');
      if (name.endsWith(".ftl") || name.endsWith(".ftlh")) {
        config.getTemplate(name);
      }
    }
  }
}
