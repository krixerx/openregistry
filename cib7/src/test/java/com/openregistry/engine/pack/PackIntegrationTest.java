package com.openregistry.engine.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openregistry.engine.RepoPaths;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * What a service's BPMN may call (docs/service-files.md). The engine reaches outside only through
 * Patchbay integrations, the backend's own paths, the domain registry's generated functions and its
 * {@code issue_certificate}, and adds each credential itself; these rules keep the BPMN on those
 * destinations. Every rule has a negative case on an inline fixture below, so a rule that stopped
 * firing fails here rather than passing silently.
 */
@Tag("pack")
class PackIntegrationTest {

  private static final String CAMUNDA = "http://camunda.org/schema/1.0/bpmn";

  private static final Path ENGINE = RepoPaths.ENGINE;

  private static final Path PATCHBAY_PACKAGES = Path.of("../patchbay/packages");

  private static final String BACKEND = "${backendBaseUrl}";

  private static final String PATCHBAY = "${patchbayBaseUrl}";

  private static final String REGISTRY_RPC = "${registryBaseUrl}/rpc/";

  /** A function a connector may call: a registry operation, or a case record's facts or update. */
  private static final Pattern REGISTRY_FUNCTION =
      Pattern.compile("(list|lookup|upsert|increment|facts|update)_[a-z][a-z0-9_]*");

  /**
   * The functions of the core's certificate register (V1__baseline.sql) a process may call: it
   * issues, while checking and withdrawing are the backend's.
   */
  private static final Set<String> CORE_REGISTRY_FUNCTIONS = Set.of("issue_certificate");

  /** The API functions a generated registry file creates. */
  private static final Pattern CREATED_FUNCTION =
      Pattern.compile("(?m)^CREATE FUNCTION api\\.([a-z][a-z0-9_]*)\\(");

  private static final String INTEGRATIONS = PATCHBAY + "/api/v1/integrations/";

  /** The integrations of Patchbay's packages (patchbay/packages/). */
  private static final Set<String> CORE_SLUGS = Set.of("mail-send", "pdf-render");

  /**
   * The person registry's integrations, called by the backend only: a process reads the person from
   * the variables the backend sets at an assisted start, never from the registry.
   */
  private static final Set<String> BACKEND_SLUGS =
      Set.of("person-find", "person-create", "person-update");

  private static final String BACKEND_SLUG_PREFIX = "person-";

  private static final Pattern SLUG = Pattern.compile("[a-z][a-z0-9-]*");

  private static final Set<String> FIXED_PATHS =
      Set.of(
          "/api/internal/documents/move-pending",
          "/api/internal/documents/server-upload",
          "/api/internal/payments/quote/${execution.processInstanceId}");

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * What a service offers its connectors: the functions the declared registries generate, and
   * further integrations a fixture declares.
   */
  record Service(Set<String> registryFunctions, Set<String> packSlugs) {}

  // ---------------------------------------------------------------------------------------------
  // Connector URLs in the pack's BPMN
  // ---------------------------------------------------------------------------------------------

  /**
   * Why a connector URL is refused, or empty when the platform API offers that destination to a
   * pack. {@code registryFunctions} are the API functions the generated registry files create;
   * {@code packSlugs} are further integrations a fixture declares.
   */
  static Optional<String> connectorUrlProblem(
      String url, Set<String> registryFunctions, Set<String> packSlugs) {
    if (url.contains("${busBaseUrl}")) {
      return Optional.of(
          "uses ${busBaseUrl}, which platform API 3.0 removed: the pack needs platform API 3.0"
              + " (call "
              + INTEGRATIONS
              + "<slug> or "
              + BACKEND
              + "/api/...)");
    }
    String lower = url.toLowerCase(Locale.ROOT);
    if (url.contains("..")
        || url.contains("?")
        || url.contains("#")
        || lower.contains("%2e")
        || lower.contains("%2f")
        || lower.contains("%3f")
        || url.contains("\\")) {
      return Optional.of("must be a plain path, without '..', a query, a fragment or escapes");
    }
    if (url.startsWith(INTEGRATIONS)) {
      String slug = url.substring(INTEGRATIONS.length());
      if (!SLUG.matcher(slug).matches()) {
        return Optional.of("integration slug '" + slug + "' must be one plain segment");
      }
      if (slug.startsWith(BACKEND_SLUG_PREFIX)) {
        return Optional.of(
            "integration '" + slug + "' is the backend's person integration, not a process's");
      }
      if (!CORE_SLUGS.contains(slug) && !packSlugs.contains(slug)) {
        return Optional.of(
            "integration '" + slug + "' is not declared by a package in patchbay/packages");
      }
      return Optional.empty();
    }
    if (url.startsWith(BACKEND + "/")) {
      String path = url.substring(BACKEND.length());
      if (FIXED_PATHS.contains(path)) {
        return Optional.empty();
      }
      return Optional.of("is not a backend path the platform API offers a pack");
    }
    if (url.startsWith(REGISTRY_RPC)) {
      String function = url.substring(REGISTRY_RPC.length());
      if (CORE_REGISTRY_FUNCTIONS.contains(function)) {
        return Optional.empty();
      }
      if (!REGISTRY_FUNCTION.matcher(function).matches()) {
        return Optional.of("registry function '" + function + "' is not one generated name");
      }
      if (!registryFunctions.contains(function)) {
        return Optional.of(
            "registry function '" + function + "' is not generated for a declared registry");
      }
      return Optional.empty();
    }
    return Optional.of(
        "must start with "
            + INTEGRATIONS
            + ", "
            + BACKEND
            + "/ or "
            + REGISTRY_RPC
            + ": a connector calls no other host");
  }

  /** Every connector rule a BPMN document breaks, each line naming the file's connector. */
  static List<String> connectorProblems(String file, String bpmnXml, Service service) {
    List<String> problems = new ArrayList<>();
    Document document;
    try {
      document = parse(bpmnXml);
    } catch (Exception e) {
      return List.of(file + ": not readable BPMN: " + e.getMessage());
    }
    NodeList connectors = document.getElementsByTagNameNS(CAMUNDA, "connector");
    for (int i = 0; i < connectors.getLength(); i++) {
      Element connector = (Element) connectors.item(i);
      String at =
          file + " " + ((Element) connector.getParentNode().getParentNode()).getAttribute("id");
      for (String header : CREDENTIAL_HEADERS) {
        if (allText(connector).toLowerCase(Locale.ROOT).contains(header)) {
          problems.add(
              at + ": sets " + header + "; the engine adds credentials, a pack never does");
        }
      }
      Element url = urlParameter(connector);
      if (url == null) {
        problems.add(at + ": connector without a url input parameter");
        continue;
      }
      if (url.getElementsByTagName("*").getLength() > 0) {
        problems.add(at + ": url must be a plain value, not a script or a map");
        continue;
      }
      String value = url.getTextContent().strip();
      connectorUrlProblem(value, service.registryFunctions(), service.packSlugs())
          .ifPresent(p -> problems.add(at + ": " + value + " " + p));
    }
    return problems;
  }

  private static Document parse(String bpmnXml) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory.newDocumentBuilder().parse(new InputSource(new StringReader(bpmnXml)));
  }

  private static final Set<String> CREDENTIAL_HEADERS =
      Set.of("x-internal-token", "x-api-key", "authorization");

  /** All attribute values and text under an element: a header name may be a key or a script. */
  private static String allText(Node node) {
    StringBuilder out = new StringBuilder();
    if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
      out.append(node.getNodeValue()).append('\n');
    }
    NamedNodeMap attributes = node.getAttributes();
    for (int i = 0; attributes != null && i < attributes.getLength(); i++) {
      out.append(attributes.item(i).getNodeValue()).append('\n');
    }
    for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
      out.append(allText(child));
    }
    return out.toString();
  }

  private static Element urlParameter(Element connector) {
    return inputParameter(connector, "url");
  }

  private static Element inputParameter(Element connector, String name) {
    NodeList params = connector.getElementsByTagNameNS(CAMUNDA, "inputParameter");
    for (int i = 0; i < params.getLength(); i++) {
      Element param = (Element) params.item(i);
      if (name.equals(param.getAttribute("name"))) {
        return param;
      }
    }
    return null;
  }

  /** The API functions the generated registry files create ({@code V1.<n>__<entity>.sql}). */
  static Set<String> declaredRegistryFunctions() throws IOException {
    Set<String> out = new TreeSet<>();
    for (Path file : files(RepoPaths.DOMAIN_REGISTRY, ".sql")) {
      if (file.getFileName().toString().startsWith("V1.")) {
        Matcher created = CREATED_FUNCTION.matcher(Files.readString(file));
        while (created.find()) {
          out.add(created.group(1));
        }
      }
    }
    return out;
  }

  /** The integrations Patchbay packages declare, from each manifest and services/ file. */
  private static Set<String> declaredSlugs(Path patchbay) throws IOException {
    Set<String> slugs = new TreeSet<>();
    for (Path dir : packageDirs(patchbay)) {
      Path manifest = dir.resolve("manifest.json");
      if (Files.isRegularFile(manifest)) {
        for (JsonNode integration : JSON.readTree(manifest.toFile()).path("integrations")) {
          slugs.add(integration.path("id").asText());
        }
      }
      for (Path service : files(dir.resolve("services"), ".json")) {
        if (service.getParent().getFileName().toString().equals("services")) {
          String name = service.getFileName().toString();
          slugs.add(name.substring(0, name.length() - ".json".length()));
        }
      }
    }
    return slugs;
  }

  @Test
  void connectorsCallOnlyTheDestinationsOfferedToAPack() throws Exception {
    Set<String> functions = declaredRegistryFunctions();
    Set<String> slugs = declaredSlugs(PATCHBAY_PACKAGES);
    Service service = new Service(functions, slugs);
    List<String> problems = new ArrayList<>();
    for (Path bpmn : files(ENGINE.resolve("processes"), ".bpmn")) {
      problems.addAll(
          connectorProblems(bpmn.getFileName().toString(), Files.readString(bpmn), service));
    }
    assertEquals(List.of(), problems);
  }

  @Test
  void theCoreRegistryFunctionsExistAndTheIssueTemplatesSendTheirFields() throws IOException {
    String baseline = Files.readString(RepoPaths.DOMAIN_REGISTRY.resolve("V1__baseline.sql"));
    Set<String> created = new TreeSet<>();
    Matcher function = CREATED_FUNCTION.matcher(baseline);
    while (function.find()) {
      created.add(function.group(1));
    }
    assertTrue(created.containsAll(CORE_REGISTRY_FUNCTIONS), created.toString());

    String issue = baseline.substring(baseline.indexOf("api.issue_certificate("));
    Matcher required = Pattern.compile("check_required\\(r, ARRAY\\[([^]]*)]").matcher(issue);
    assertTrue(required.find());
    Set<String> fields = new TreeSet<>(List.of(required.group(1).replace("'", "").split(",\\s*")));
    int templates = 0;
    for (Path template : files(ENGINE.resolve("templates"), ".json.ftl")) {
      String text = Files.readString(template);
      if (!text.contains("issue_certificate payload")) {
        continue;
      }
      templates++;
      Set<String> sent = new TreeSet<>();
      Matcher key =
          Pattern.compile("(?m)^\\s*\"(\\w+)\":")
              .matcher(text.substring(text.indexOf("\"row\": {") + 8));
      while (key.find()) {
        sent.add(key.group(1));
      }
      assertEquals(fields, sent, template.toString());
    }
    assertTrue(templates > 0);
  }

  private static String bpmn(String url, String headers) {
    return """
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn" id="d">
          <process id="p">
            <serviceTask id="t">
              <extensionElements>
                <camunda:connector>
                  <camunda:connectorId>http-connector</camunda:connectorId>
                  <camunda:inputOutput>
                    <camunda:inputParameter name="method">POST</camunda:inputParameter>
                    <camunda:inputParameter name="url">%s</camunda:inputParameter>
                    %s
                  </camunda:inputOutput>
                </camunda:connector>
              </extensionElements>
            </serviceTask>
          </process>
        </definitions>
        """
        .formatted(url, headers);
  }

  private static List<String> connectorProblemsOf(String url, String headers) {
    return connectorProblems("fixture.bpmn", bpmn(url, headers), fixtureService());
  }

  private static Service fixtureService() {
    return new Service(Set.of("list_vehicles", "lookup_vehicles"), Set.of("pack-land-registry"));
  }

  @Test
  void allowedDestinationsPass() {
    for (String allowed :
        List.of(
            INTEGRATIONS + "mail-send",
            INTEGRATIONS + "pdf-render",
            INTEGRATIONS + "pack-land-registry",
            BACKEND + "/api/internal/documents/server-upload",
            BACKEND + "/api/internal/documents/move-pending",
            REGISTRY_RPC + "lookup_vehicles",
            REGISTRY_RPC + "list_vehicles",
            REGISTRY_RPC + "issue_certificate",
            BACKEND + "/api/internal/payments/quote/${execution.processInstanceId}")) {
      assertEquals(List.of(), connectorProblemsOf(allowed, ""), allowed);
    }
  }

  @Test
  void aBackendInternalPathPasses() {
    // Scenario: Connector to an offered backend path.
    assertEquals(
        List.of(), connectorProblemsOf(BACKEND + "/api/internal/documents/server-upload", ""));
  }

  @Test
  void anUndeclaredIntegrationIsRefusedNamingTheConnectorAndTheSlug() {
    List<String> problems = connectorProblemsOf(INTEGRATIONS + "pack-unknown", "");
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("fixture.bpmn t"), problems.get(0));
    assertTrue(problems.get(0).contains("pack-unknown"), problems.get(0));
  }

  @Test
  void aLiteralHostIsRefused() {
    List<String> problems = connectorProblemsOf("http://backend:8085/api/internal/cases", "");
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("must start with"), problems.get(0));
  }

  @Test
  void theRemovedBusAddressIsRefusedWithThePlatformVersion() {
    List<String> problems = connectorProblemsOf("${busBaseUrl}/api/v1/send", "");
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(problems.get(0).contains("platform API 3.0"), problems.get(0));
  }

  @Test
  void otherDestinationsThePackMayNotCallAreRefused() {
    Map<String, String> refused = new LinkedHashMap<>();
    // A host that merely starts like the bean, or hides behind it.
    refused.put(PATCHBAY + ".evil.example/api/v1/integrations/mail-send", "must start with");
    refused.put(PATCHBAY + "@evil.example/api/v1/integrations/mail-send", "must start with");
    refused.put(PATCHBAY + "/api/v1/integrations", "must start with");
    refused.put("${frontendBaseUrl}/api/v1/integrations/mail-send", "must start with");
    // Patchbay's own surfaces other than the integration API.
    refused.put(PATCHBAY + "/admin/integrations", "must start with");
    refused.put(PATCHBAY + "/actuator/health", "must start with");
    // Slugs that are not one plain segment, or not core and not declared.
    refused.put(INTEGRATIONS + "mail-send/extra", "one plain segment");
    refused.put(INTEGRATIONS + "mail-send/", "one plain segment");
    refused.put(INTEGRATIONS + "Mail-Send", "one plain segment");
    refused.put(INTEGRATIONS + "mailsend", "is not declared by a package in patchbay/packages");
    // A pack slug is declared by a package of this pack, not by any pack.
    refused.put(INTEGRATIONS + "pack-other", "is not declared by a package in patchbay/packages");
    // The person integrations are declared, but only the backend calls them.
    refused.put(INTEGRATIONS + "person-find", "the backend's person integration");
    refused.put(INTEGRATIONS + "person-update", "the backend's person integration");
    refused.put(INTEGRATIONS + "person-other", "the backend's person integration");
    // Dot segments, queries, fragments and their escaped forms.
    refused.put(INTEGRATIONS + "mail-send?target=evil", "plain path");
    refused.put(INTEGRATIONS + "mail-send#x", "plain path");
    refused.put(INTEGRATIONS + "../../admin/integrations", "plain path");
    refused.put(INTEGRATIONS + "%2e%2e/admin", "plain path");
    refused.put(BACKEND + "/api/internal/documents/%2e%2e/cases", "plain path");
    refused.put(REGISTRY_RPC + "lookup_vehicles/../../internal", "plain path");
    refused.put(REGISTRY_RPC + "lookup_vehicles?vin=${objectId}", "plain path");
    // Backend paths the platform API does not offer.
    refused.put(BACKEND + "/api/internal/case-index", "not a backend path");
    refused.put(BACKEND + "/api/internal/documents/server-upload/extra", "not a backend path");
    refused.put(BACKEND + "/engine-rest/process-definition", "not a backend path");
    refused.put(BACKEND + "/pack/land-registry/parcels/1", "not a backend path");
    refused.put(BACKEND + "/api/internal/registry/vehicles", "not a backend path");
    refused.put(BACKEND + "/api/public/registry/vehicles", "not a backend path");
    refused.put(BACKEND + "api/internal/documents/server-upload", "must start with");
    // Registry functions that are not generated, or not generated for a declared registry.
    refused.put(REGISTRY_RPC + "upsert_vehicles", "not generated for a declared registry");
    refused.put(REGISTRY_RPC + "lookup_people", "not generated for a declared registry");
    refused.put(REGISTRY_RPC + "check_row", "not one generated name");
    // A case record's form functions are the backend's, never a connector's.
    refused.put(REGISTRY_RPC + "submit_business_applications", "not one generated name");
    refused.put(REGISTRY_RPC + "save_draft_business_applications", "not one generated name");
    refused.put(REGISTRY_RPC + "get_business_applications", "not one generated name");
    // The backend checks and withdraws certificates; a process only issues them.
    refused.put(REGISTRY_RPC + "withdraw_certificate", "not one generated name");
    refused.put(REGISTRY_RPC + "verify_certificate", "not one generated name");
    refused.put(REGISTRY_RPC + "get_certificate", "not one generated name");
    refused.put(REGISTRY_RPC + "issue_certificate/", "not one generated name");
    refused.put(REGISTRY_RPC + "issue_certificates", "not one generated name");
    refused.put(REGISTRY_RPC + "lookup_vehicles/", "not one generated name");
    refused.put(REGISTRY_RPC, "not one generated name");
    refused.put("${registryBaseUrl}/vehicles", "must start with");
    refused.put("${registryBaseUrl}/", "must start with");
    refused.put("${registryBaseUrl}.evil.example/rpc/lookup_vehicles", "must start with");
    refused.forEach(
        (url, reason) -> {
          List<String> problems = connectorProblemsOf(url, "");
          assertEquals(1, problems.size(), url + " -> " + problems);
          assertTrue(problems.get(0).contains(reason), url + " -> " + problems.get(0));
        });
  }

  @Test
  void aConnectorMustHaveAPlainUrlParameter() {
    String noUrl = bpmn("x", "").replace("name=\"url\"", "name=\"address\"");
    List<String> problems = connectorProblems("f.bpmn", noUrl, fixtureService());
    assertTrue(problems.get(0).contains("without a url"), problems.toString());
    String scripted = bpmn("<camunda:script scriptFormat=\"groovy\">x</camunda:script>", "");
    problems = connectorProblems("f.bpmn", scripted, fixtureService());
    assertTrue(problems.get(0).contains("plain value"), problems.toString());
  }

  @Test
  void aConnectorThatSetsACredentialHeaderIsRefused() {
    for (String header :
        List.of(
            "X-Internal-Token",
            "x-internal-token",
            "X-API-Key",
            "X-Api-Key",
            "Authorization",
            "authorization")) {
      String headers =
          "<camunda:inputParameter name=\"headers\"><camunda:map>"
              + "<camunda:entry key=\"Content-Type\">application/json</camunda:entry>"
              + "<camunda:entry key=\""
              + header
              + "\">${secret}</camunda:entry>"
              + "</camunda:map></camunda:inputParameter>";
      List<String> problems = connectorProblemsOf(INTEGRATIONS + "mail-send", headers);
      assertEquals(1, problems.size(), header + " -> " + problems);
      assertTrue(problems.get(0).contains(header.toLowerCase(Locale.ROOT)), problems.get(0));
    }
    // The header named in a script, not as a map key.
    String scripted =
        "<camunda:inputParameter name=\"headers\"><camunda:script scriptFormat=\"juel\">"
            + "${{'X-Internal-Token': 'x'}}</camunda:script></camunda:inputParameter>";
    assertEquals(1, connectorProblemsOf(INTEGRATIONS + "mail-send", scripted).size());
    // Ordinary headers are fine.
    String ordinary =
        "<camunda:inputParameter name=\"headers\"><camunda:map>"
            + "<camunda:entry key=\"Content-Type\">application/json</camunda:entry>"
            + "</camunda:map></camunda:inputParameter>";
    assertEquals(List.of(), connectorProblemsOf(INTEGRATIONS + "mail-send", ordinary));
  }

  private static List<Path> packageDirs(Path patchbay) throws IOException {
    if (!Files.isDirectory(patchbay)) {
      return List.of();
    }
    try (Stream<Path> list = Files.list(patchbay)) {
      return list.filter(Files::isDirectory).sorted().toList();
    }
  }

  @Test
  void thePackagesDeclareTheCoreAndThePersonIntegrations() throws IOException {
    Set<String> expected = new TreeSet<>(CORE_SLUGS);
    expected.addAll(BACKEND_SLUGS);
    assertEquals(expected, declaredSlugs(PATCHBAY_PACKAGES));
    assertTrue(BACKEND_SLUGS.stream().allMatch(slug -> slug.startsWith(BACKEND_SLUG_PREFIX)));
  }

  // ---------------------------------------------------------------------------------------------
  // Expressions that reach reflection or the engine (defence in depth, NOT the fix)
  // ---------------------------------------------------------------------------------------------

  /**
   * Spellings that reach reflection, the engine or arbitrary classes from a JUEL or FreeMarker
   * expression. A text scan: it is bypassable (string concatenation, {@code "get"+"Class"},
   * FreeMarker's {@code ?lower_case}/{@code ?interpret} tricks, unusual whitespace or unicode
   * escapes), so it catches only the plain forms and the honest mistake. The guard that actually
   * closes the hole is in the engine (handoffs.md, "Restricting beans does not stop a pack BPMN
   * from reaching secrets"); this check says "no" early, at pack check time.
   */
  private static final Map<String, Pattern> REFLECTION = new LinkedHashMap<>();

  static {
    REFLECTION.put("getClass", Pattern.compile("getClass"));
    REFLECTION.put("forName", Pattern.compile("forName"));
    REFLECTION.put("processEngine", Pattern.compile("processEngine", Pattern.CASE_INSENSITIVE));
    REFLECTION.put("?new", Pattern.compile("\\?\\s*new\\b"));
    REFLECTION.put("?api", Pattern.compile("\\?\\s*api\\b"));
    REFLECTION.put("Execute", Pattern.compile("\\bExecute\\b"));
    REFLECTION.put("ObjectConstructor", Pattern.compile("ObjectConstructor"));
  }

  /** The reflection spellings in a pack file's text; empty when it holds none. */
  static List<String> reflectionProblems(String file, String text) {
    List<String> problems = new ArrayList<>();
    REFLECTION.forEach(
        (name, pattern) -> {
          if (pattern.matcher(text).find()) {
            problems.add(file + ": uses " + name + ", which reaches reflection or the engine");
          }
        });
    return problems;
  }

  @Test
  void packExpressionsAndTemplatesUseNoReflection() throws IOException {
    List<String> problems = new ArrayList<>();
    for (String dir : List.of("processes", "templates", "documents")) {
      for (Path file : files(ENGINE.resolve(dir), "")) {
        String name = file.toString();
        if (name.endsWith(".bpmn")
            || name.endsWith(".dmn")
            || name.endsWith(".ftl")
            || name.endsWith(".ftlh")) {
          problems.addAll(
              reflectionProblems(ENGINE.relativize(file).toString(), Files.readString(file)));
        }
      }
    }
    assertEquals(List.of(), problems);
  }

  @Test
  void reflectionSpellingsAreRefused() {
    Map<String, String> cases = new LinkedHashMap<>();
    cases.put("${''.getClass().forName('java.lang.System')}", "getClass");
    cases.put("${Class.forName('java.lang.System')}", "forName");
    cases.put("${execution.processEngine.processEngineConfiguration.dataSource}", "processEngine");
    cases.put("${execution.getProcessEngineServices().runtimeService}", "processEngine");
    cases.put("${execution.getProcessEngine()}", "processEngine");
    cases.put("${\"freemarker.template.utility.ObjectConstructor\"?new()}", "?new");
    cases.put("${x ? new()}", "?new");
    cases.put("${\"freemarker.template.utility.Execute\"?new()(\"id\")}", "Execute");
    cases.put("<#assign c = 'x'>ObjectConstructor", "ObjectConstructor");
    cases.put("${bean?api.class}", "?api");
    cases.forEach(
        (text, name) -> {
          List<String> problems = reflectionProblems("f.json.ftl", text);
          if (problems.stream().noneMatch(p -> p.contains("uses " + name + ","))) {
            fail("expected " + name + " in " + problems + " for " + text);
          }
        });
    // Ordinary expressions and prose pass; the scan names tokens, not words like "execute".
    for (String ok :
        List.of(
            "${execution.processInstanceId}",
            "${applicant.name?json_string}",
            "${(items?size)!0}",
            "Please execute the form and renew the news",
            "${x?new_line}")) {
      assertEquals(List.of(), reflectionProblems("f", ok), ok);
    }
  }

  // ---------------------------------------------------------------------------------------------

  private static List<Path> files(Path dir, String suffix) throws IOException {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> walk = Files.walk(dir)) {
      return walk.filter(Files::isRegularFile)
          .filter(p -> p.toString().endsWith(suffix))
          .sorted()
          .toList();
    }
  }
}
