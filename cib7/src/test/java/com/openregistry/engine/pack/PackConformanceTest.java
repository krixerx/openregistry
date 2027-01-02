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
 * The rules every service must keep in {@code processes/}, {@code templates/} and {@code
 * documents/} (docs/service-files.md).
 */
@Tag("pack")
@SpringBootTest
@ActiveProfiles("test")
class PackConformanceTest {

  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";

  private static final Path PACK = RepoPaths.ENGINE;

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final Set<String> RELEASED_CLASSES =
      Set.of("com.openregistry.engine.consent.ConsentPartiesListener");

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

  /** Decisions and forms are bound by deployment, so they must be deployed with their process. */
  @Test
  void everyServiceFolderIsOneDeploymentWithAllItsFiles() throws IOException {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    List<Path> services;
    try (Stream<Path> dirs = Files.list(PACK.resolve("processes"))) {
      services = dirs.filter(Files::isDirectory).sorted().toList();
    }
    assertFalse(services.isEmpty(), "the pack has no processes/<service>/ folder");
    for (Path service : services) {
      String name = service.getFileName().toString();
      Deployment deployment =
          repositoryService
              .createDeploymentQuery()
              .deploymentName(name)
              .orderByDeploymentTime()
              .desc()
              .list()
              .get(0);
      Set<String> deployed =
          new TreeSet<>(repositoryService.getDeploymentResourceNames(deployment.getId()));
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
        repositoryService.createDeploymentQuery().deploymentName("SpringAutoDeployment").count(),
        "the starter's single-bundle auto-deploy must be off");
  }

  /** The engine deploys a missing or misnamed form without an error (process-artifacts P1). */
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

  /** See {@link BpmnPatterns}. */
  @Test
  void loopsAreSubprocessesWithLocalOutputs() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path bpmn : files(PACK.resolve("processes"), ".bpmn")) {
      problems.addAll(BpmnPatterns.problems(bpmn.getFileName().toString(), Files.readString(bpmn)));
    }
    assertEquals(List.of(), problems);
  }

  /** See {@link DmnSafety}. */
  @Test
  void decisionsArePlainFeel() throws IOException {
    List<String> problems = new ArrayList<>();
    for (Path dmn : files(PACK.resolve("processes"), ".dmn")) {
      problems.addAll(DmnSafety.problems(dmn.getFileName().toString(), Files.readString(dmn)));
    }
    assertEquals(List.of(), problems);
  }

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

  /** Holds even without the {@link DmnSafety} check. */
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

  /** Otherwise an applicant could choose their own fee (docs/security.md rule 4). */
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

  /** Otherwise the invoice link in the email would open nothing. */
  @Test
  void theInvoiceOfAFeeIsADocumentItsProcessCreates() throws Exception {
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    for (Path rule : files(RepoPaths.BACKEND.resolve("payment"), ".yaml")) {
      Map<?, ?> fee = yaml.load(Files.readString(rule));
      Set<String> created = new TreeSet<>();
      for (Path bpmn : files(PACK.resolve("processes"), ".bpmn")) {
        String xml = Files.readString(bpmn);
        if (!xml.contains("<bpmn:process id=\"" + fee.get("process") + "\"")) {
          continue;
        }
        for (Path descriptor : files(RepoPaths.DOCUMENT_SERVICE.resolve("documents"), ".yaml")) {
          String template = descriptor.getFileName().toString().replace(".yaml", "");
          if (xml.contains("templates/create-" + template + ".json.ftl")) {
            Map<?, ?> declared = yaml.load(Files.readString(descriptor));
            created.add(String.valueOf(declared.get("category")));
          }
        }
      }
      assertTrue(
          created.contains(String.valueOf(fee.get("invoice"))),
          rule.getFileName() + ": invoice " + fee.get("invoice") + " is not in " + created);
    }
  }

  /** The document service refuses an undeclared one, and the case stops with an incident. */
  @Test
  void templatesFileOnlyDeclaredCategories() throws Exception {
    Path declaration = RepoPaths.DOCUMENT_SERVICE.resolve("documents.json");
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

  @Test
  void everyPayloadTemplateCompiles() throws IOException {
    Configuration config = new Configuration(Configuration.VERSION_2_3_29);
    config.setTemplateLoader(new ClassTemplateLoader(PackConformanceTest.class, "/templates"));
    for (Path template : files(PACK.resolve("templates"), ".ftl")) {
      config.getTemplate(template.getFileName().toString());
    }
  }

  /**
   * With the settings of the {@code documents} bean, where a leftover {@code ?html} is an error.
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
