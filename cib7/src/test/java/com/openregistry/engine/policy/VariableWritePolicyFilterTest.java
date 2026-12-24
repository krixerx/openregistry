package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import com.openregistry.engine.owner.CaseOwner;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.identity.Group;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.task.Task;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Negative tests for docs/security.md rule 2, end to end through the real {@code /engine-rest}
 * security chain: JWT validation, the CIB seven security starter's engine authentication filter,
 * {@link VariableWritePolicyFilter} and the engine's JAX-RS resources.
 *
 * <p>Tokens are signed with a key generated here and served from a local JWKS endpoint that {@code
 * spring.security.oauth2.resourceserver.jwt.jwk-set-uri} points at, so no Keycloak is needed. Users
 * and groups live in the H2 identity tables (the Keycloak identity provider is mocked out).
 *
 * <p>{@code policyTest} (src/test/resources/authz) has an applicant form allowing {@code note} and
 * {@code amount}, and a review form allowing {@code decision} and {@code sendBackReason}; {@code
 * noPolicyTest} has no policy at all; {@code formRefTest} has a bare-formKey task its policy names
 * and a form ref its policy does not; {@code startRequiredTest} requires a {@code note} at start.
 * The value schemas (authz/schemas) constrain {@code note} to non-blank and {@code amount} to 1 to
 * 10 on the applicant form ({@code note} only at start), and require a {@code decision} on the
 * review form.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "app.backoffice.ingress-token=" + VariableWritePolicyFilterTest.INGRESS_TOKEN,
      "camunda.bpm.job-execution.enabled=false",
      // Hidden here so the REST start of a hidden service is tested with a real token.
      "openregistry.hidden-services=vehicle-registration",
      // Keycloak group ids contain hyphens; the H2 identity tables reject them by default.
      "camunda.bpm.generic-properties.properties.group-resource-whitelist-pattern=[a-zA-Z0-9_-]+",
      "app.variable-policy.locations=classpath*:processes/*/variable-policy.json,"
          + "classpath*:authz/*variable-policy.json",
      "app.form-schemas.locations=classpath*:processes/*/schemas/*.json,"
          + "classpath*:authz/schemas/*.json"
    })
@ActiveProfiles("test")
class VariableWritePolicyFilterTest {

  /** Every caller here comes through the back office, so staff reach the variable policy. */
  static final String INGRESS_TOKEN = "test-ingress-token";

  private static final String ISSUER = "http://issuer.test/realms/openregistry";

  private static final RSAKey KEY;
  private static final HttpServer JWKS;

  static {
    try {
      KEY = new RSAKeyGenerator(2048).keyID("test-key").generate();
      JWKS = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      byte[] jwks = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
      JWKS.createContext(
          "/certs",
          exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(jwks);
            }
          });
      JWKS.start();
    } catch (JOSEException | IOException e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @DynamicPropertySource
  static void jwks(DynamicPropertyRegistry registry) {
    registry.add(
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
        () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/certs");
    registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
  }

  @AfterAll
  static void stopJwks() {
    JWKS.stop(0);
  }

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @LocalServerPort private int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void setUp() {
    IdentityService identity = processEngine.getIdentityService();
    identity.clearAuthentication();
    member("bart", "applicant");
    member("homer", "civil-servant");
    member("admin", "openregistry-admin");
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("policyTest")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("variable-policy-test")
          .addClasspathResource("authz/variable-policy-test.bpmn")
          .deploy();
    }
  }

  @Test
  void tokenWithWrongAudienceOrIssuerIsRejected() throws Exception {
    assertEquals(200, get(token("bart", ISSUER, "openregistry-rest-api")).statusCode());
    assertEquals(401, get(token("bart", ISSUER, "some-other-api")).statusCode());
    // No `aud` claim at all (e.g. a bare client-credentials token): 401, not a 500.
    assertEquals(401, get(token("bart", ISSUER, null)).statusCode());
    assertEquals(
        401,
        get(token("bart", "http://evil.test/realms/openregistry", "openregistry-rest-api"))
            .statusCode());
    assertEquals(401, get(token("bart", null, "openregistry-rest-api")).statusCode());
  }

  @Test
  void anonymousRequestsAreRejectedIncludingTheServiceList() throws Exception {
    // The service list was anonymous here until the backend's /api/public/services took it over.
    // The engine's own whitelist, which the security starter leaves out, is closed as well.
    for (String path :
        List.of(
            "/process-definition",
            "/task",
            "/engine",
            "/identity/verify",
            "/identity/password-policy",
            "/configuration",
            "/setup/status")) {
      HttpRequest request =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest" + path))
              .GET()
              .build();
      int status = http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
      assertTrue(status == 401 || status == 403, path + " answered " + status);
    }
  }

  @Test
  void engineUserIsPreferredUsernameNotSubject() throws Exception {
    // Keycloak's `sub` is a UUID; the engine knows users by login name.
    assertEquals(
        401, get(token("uuid-of-bart", null, ISSUER, "openregistry-rest-api")).statusCode());

    HttpRequest start =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:"
                        + port
                        + "/engine-rest/process-definition/key/policyTest/start"))
            .header(
                "Authorization",
                "Bearer " + token("uuid-of-bart", "bart", ISSUER, "openregistry-rest-api"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{}"))
            .build();
    HttpResponse<String> response = http.send(start, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    String marker = "\"id\":\"";
    int at = response.body().indexOf(marker) + marker.length();
    String pi = response.body().substring(at, response.body().indexOf('"', at));
    assertEquals("bart", processEngine.getRuntimeService().getVariable(pi, "initiator"));
  }

  private HttpResponse<String> get(String bearer) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest/task"))
            .header("Authorization", "Bearer " + bearer)
            .GET()
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void hiddenServiceIsNeitherListedNorStartable() throws Exception {
    HttpResponse<String> listed =
        request("bart", "GET", "/process-definition?latestVersion=true", "");
    assertEquals(200, listed.statusCode(), listed.body());
    assertTrue(listed.body().contains("\"key\":\"businessRegistration\""), listed.body());
    assertFalse(listed.body().contains("vehicleRegistration"), listed.body());

    HttpResponse<String> started =
        post("bart", "/process-definition/key/vehicleRegistration/start", "{}");
    assertEquals(404, started.statusCode(), started.body());
    assertTrue(started.body().contains("vehicleRegistration"), started.body());
    assertEquals(
        0,
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processDefinitionKey("vehicleRegistration")
            .count());
    assertEquals(
        0,
        processEngine
            .getRepositoryService()
            .createDecisionDefinitionQuery()
            .decisionDefinitionKey("vehicle-auto-approval")
            .count());
  }

  @Test
  void applicantCannotAddConfigBeanDecisionOrDmnOutputToOwnForm() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    Task task = openTask(pi);
    for (String forbidden :
        List.of(
            "backendBaseUrl",
            "patchbayBaseUrl",
            "registryBaseUrl",
            "decision",
            "autoDecision",
            "initiator")) {
      HttpResponse<String> response =
          post(
              "bart",
              "/task/" + task.getId() + "/complete",
              "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"},\""
                  + forbidden
                  + "\":{\"value\":\"x\",\"type\":\"String\"}}}");
      assertEquals(403, response.statusCode(), forbidden + ": " + response.body());
      assertTrue(response.body().contains("\"VariablePolicyViolation\""), response.body());
      assertTrue(
          response.body().contains("variable '" + forbidden + "' is not writable"),
          response.body());
      assertNotNull(
          processEngine.getTaskService().createTaskQuery().taskId(task.getId()).singleResult(),
          "task stays open after a refused completion with " + forbidden);
      // initiator was set by the engine at start; the refused write must not have replaced it.
      assertEquals(
          forbidden.equals("initiator") ? "bart" : null,
          processEngine.getRuntimeService().getVariable(pi, forbidden),
          forbidden + " unchanged");
    }
  }

  @Test
  void applicantCompletesOwnFormWithAllowedVariables() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    Task task = openTask(pi);
    HttpResponse<String> response =
        post(
            "bart",
            "/task/" + task.getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"},"
                + "\"amount\":{\"value\":3,\"type\":\"Integer\"}}}");
    assertEquals(204, response.statusCode(), response.body());
    assertEquals("hi", processEngine.getRuntimeService().getVariable(pi, "note"));
    assertEquals("Task_Review", openTask(pi).getTaskDefinitionKey());
  }

  @Test
  void reviewerMayWriteDecisionButNotApplicantFields() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    Task review = openTask(pi);

    HttpResponse<String> refused =
        post(
            "homer",
            "/task/" + review.getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"rewritten\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(refused.body().contains("from form 'policy-review'"), refused.body());

    HttpResponse<String> accepted =
        post(
            "homer",
            "/task/" + review.getId() + "/complete",
            "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}");
    assertEquals(204, accepted.statusCode(), accepted.body());
  }

  @Test
  void reviewCompletedWithNoValuesIsRefusedAndStaysOpen() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    Task review = openTask(pi);
    for (String[] call :
        List.of(
            new String[] {"/complete", "{}"},
            new String[] {"/complete", ""},
            new String[] {"/complete", "{\"variables\":{}}"},
            new String[] {"/submit-form", "{}"})) {
      HttpResponse<String> refused = post("homer", "/task/" + review.getId() + call[0], call[1]);
      assertEquals(400, refused.statusCode(), call[0] + " " + call[1] + ": " + refused.body());
      assertTrue(refused.body().contains("invalid value for form 'policy-review'"), refused.body());
      assertNotNull(
          processEngine.getTaskService().createTaskQuery().taskId(review.getId()).singleResult(),
          "review stays open after " + call[0] + " " + call[1]);
    }
    HttpResponse<String> accepted =
        post(
            "homer",
            "/task/" + review.getId() + "/complete",
            "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}");
    assertEquals(204, accepted.statusCode(), accepted.body());
  }

  @Test
  void startWithoutARequiredValueIsRefusedAndStartsNothing() throws Exception {
    for (String body : List.of("{}", "", "{\"variables\":{}}")) {
      HttpResponse<String> refused =
          post("bart", "/process-definition/key/startRequiredTest/start", body);
      assertEquals(400, refused.statusCode(), body + ": " + refused.body());
      assertTrue(
          refused.body().contains("invalid value when starting 'startRequiredTest'"),
          refused.body());
    }
    assertEquals(
        0,
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processDefinitionKey("startRequiredTest")
            .count());
    HttpResponse<String> accepted =
        post(
            "bart",
            "/process-definition/key/startRequiredTest/start",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}");
    assertEquals(200, accepted.statusCode(), accepted.body());
  }

  @Test
  void anAdministratorMayStillCompleteAReviewWithNoValues() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    assertEquals(
        204, post("admin", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
  }

  @Test
  void startWithUnlistedVariableIsRefused() throws Exception {
    HttpResponse<String> refused =
        post(
            "bart",
            "/process-definition/key/policyTest/start",
            "{\"variables\":{\"autoDecision\":{\"value\":\"approve\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(refused.body().contains("when starting 'policyTest'"), refused.body());

    HttpResponse<String> accepted =
        post(
            "bart",
            "/process-definition/key/policyTest/start",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}");
    assertEquals(200, accepted.statusCode(), accepted.body());
  }

  @Test
  void noApplicantOrCivilServantStartCanSetTheAssistedStartVariables() throws Exception {
    for (String service : List.of("policyTest", "vehicleRegistration", "businessRegistration")) {
      long before = instances(service);
      for (String user : List.of("bart", "homer")) {
        for (String variable : CaseOwner.VARIABLES) {
          HttpResponse<String> refused =
              post(
                  user,
                  "/process-definition/key/" + service + "/start",
                  "{\"variables\":{\""
                      + variable
                      + "\":{\"value\":\"person:x\",\"type\":\"String\"}}}");
          assertEquals(403, refused.statusCode(), user + " " + service + " " + refused.body());
          assertTrue(refused.body().contains("'" + variable + "'"), user + " " + refused.body());
        }
      }
      assertEquals(before, instances(service));
    }
  }

  @Test
  void restStartTakesTheCaseLanguageFromAcceptLanguage() throws Exception {
    assertEquals("es", caseLanguage(startWithLanguage("es-CU, en;q=0.5")));
    assertEquals("en", caseLanguage(startWithLanguage("fr-CA, en;q=0.5")));
    assertEquals("en", caseLanguage(startWithLanguage("*")));
    assertEquals("en", caseLanguage(startWithLanguage("en;q=nonsense")));
    assertEquals("en", caseLanguage(start("bart", "policyTest", "{}")));
  }

  @Test
  void startBodyCannotSetTheCaseLanguage() throws Exception {
    long before = instances("policyTest");
    HttpResponse<String> refused =
        post(
            "bart",
            "/process-definition/key/policyTest/start",
            "{\"variables\":{\"caseLanguage\":{\"value\":\"ar\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(
        refused
            .body()
            .contains("variable 'caseLanguage' is not writable when starting 'policyTest'"),
        refused.body());
    assertEquals(before, instances("policyTest"));
  }

  @Test
  void taskCompletionCannotChangeTheCaseLanguage() throws Exception {
    String pi = startWithLanguage("es");
    Task task = openTask(pi);
    HttpResponse<String> refused =
        post(
            "bart",
            "/task/" + task.getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"},"
                + "\"caseLanguage\":{\"value\":\"en\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(
        refused
            .body()
            .contains("variable 'caseLanguage' is not writable from form 'policy-applicant'"),
        refused.body());
    assertNotNull(
        processEngine.getTaskService().createTaskQuery().taskId(task.getId()).singleResult());
    assertEquals("es", caseLanguage(pi));
  }

  @Test
  void aPolicyListingTheCaseLanguageStopsTheEngine() {
    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () ->
                new VariablePolicyRegistry(
                    new String[] {"classpath*:language/reserved.variable-policy.json"}));
    assertTrue(refused.getMessage().contains("'caseLanguage' is reserved"), refused.getMessage());
  }

  private String startWithLanguage(String acceptLanguage) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:"
                        + port
                        + "/engine-rest/process-definition/key/policyTest/start"))
            .header("Authorization", "Bearer " + token("bart"))
            .header("Content-Type", "application/json")
            .header("Accept-Language", acceptLanguage)
            .POST(HttpRequest.BodyPublishers.ofString("{}"))
            .build();
    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), response.body());
    String marker = "\"id\":\"";
    int at = response.body().indexOf(marker) + marker.length();
    return response.body().substring(at, response.body().indexOf('"', at));
  }

  private String caseLanguage(String processInstanceId) {
    return (String)
        processEngine.getRuntimeService().getVariable(processInstanceId, "caseLanguage");
  }

  private long instances(String key) {
    return processEngine
        .getRuntimeService()
        .createProcessInstanceQuery()
        .processDefinitionKey(key)
        .count();
  }

  @Test
  void startInstructionsAndSkipFlagsAreAdminOnly() throws Exception {
    assertEquals(
        403,
        post(
                "bart",
                "/process-definition/key/policyTest/start",
                "{\"startInstructions\":[{\"type\":\"startBeforeActivity\","
                    + "\"activityId\":\"Task_Review\"}]}")
            .statusCode());
    assertEquals(
        403,
        post("bart", "/process-definition/key/policyTest/start", "{\"skipCustomListeners\":true}")
            .statusCode());
  }

  @Test
  void applicantCannotWriteVariablesOutsideAForm() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    String var = "{\"value\":\"approve\",\"type\":\"String\"}";
    assertEquals(403, send("bart", "PUT", "/process-instance/" + pi + "/variables/decision", var));
    assertEquals(
        403,
        send(
            "bart",
            "POST",
            "/process-instance/" + pi + "/variables",
            "{\"modifications\":{\"decision\":" + var + "}}"));
    assertEquals(403, send("bart", "DELETE", "/process-instance/" + pi + "/variables/note", ""));
    assertEquals(
        403,
        send(
            "bart",
            "POST",
            "/message",
            "{\"messageName\":\"x\",\"processInstanceId\":\"" + pi + "\"}"));
    String taskId = openTask(pi).getId();
    assertEquals(403, send("bart", "PUT", "/task/" + taskId + "/variables/decision", var));
    assertNull(processEngine.getRuntimeService().getVariable(pi, "decision"));
  }

  @Test
  void onlyAnAdministratorReachesTheAdHocSubprocessEndpoints() throws Exception {
    String path = "/execution/" + start("bart", "policyTest", "{}") + "/ad-hoc-activities/";
    String variables = "\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}";
    String activate = "{\"activities\":[{\"activityId\":\"x\"," + variables + "}]}";
    for (String user : List.of("bart", "homer")) {
      assertRefusedByTheFilter(post(user, path + "activate", activate));
      assertRefusedByTheFilter(post(user, path + "complete", "{" + variables + "}"));
    }
    // The execution is no ad-hoc subprocess, so the engine itself refuses what the filter passes.
    int passed = send("admin", "POST", path + "complete", "{" + variables + "}");
    assertTrue(passed != 403 && passed >= 400, "answered " + passed);
  }

  /** The engine's own authorization may answer 403 too, which would hide a gap in the filter. */
  private static void assertRefusedByTheFilter(HttpResponse<String> response) {
    assertEquals(403, response.statusCode());
    assertTrue(response.body().contains("VariablePolicyViolation"), response.body());
  }

  @Test
  void pathTricksDoNotBypassThePolicy() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    String taskId = openTask(pi).getId();
    String body = "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}";
    assertEquals(403, send("bart", "POST", "/engine/default/task/" + taskId + "/complete", body));
    assertEquals(403, send("bart", "POST", "/task/" + taskId + "/compl%65te", body));
    assertEquals(403, send("bart", "POST", "/task/" + taskId + "/complete/", body));
    assertEquals(
        403,
        send(
            "bart",
            "POST",
            "/task/" + taskId + "/complete",
            "{\"Variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}"));
    assertNotNull(processEngine.getTaskService().createTaskQuery().taskId(taskId).singleResult());
  }

  @Test
  void draftsUseTheFormAllowlist() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    String taskId = openTask(pi).getId();
    assertEquals(
        204,
        send(
            "bart",
            "POST",
            "/task/" + taskId + "/localVariables",
            "{\"modifications\":{\"note\":{\"value\":\"draft\",\"type\":\"String\"}}}"));
    assertEquals(
        403,
        send(
            "bart",
            "POST",
            "/task/" + taskId + "/localVariables",
            "{\"modifications\":{\"patchbayBaseUrl\":{\"value\":\"http://evil\",\"type\":\"String\"}}}"));
  }

  @Test
  void applicantCannotCompleteOwnFormWithOutOfRangeValues() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    Task task = openTask(pi);
    for (String bad :
        List.of(
            "\"amount\":{\"value\":0,\"type\":\"Integer\"}",
            "\"amount\":{\"value\":11,\"type\":\"Integer\"}",
            "\"amount\":{\"value\":\"3\",\"type\":\"String\"}",
            "\"note\":{\"value\":\"   \",\"type\":\"String\"}",
            "\"note\":{\"value\":\"[1]\",\"type\":\"Json\"}")) {
      HttpResponse<String> response =
          post("bart", "/task/" + task.getId() + "/complete", "{\"variables\":{" + bad + "}}");
      assertEquals(400, response.statusCode(), bad + ": " + response.body());
      assertTrue(
          response.body().contains("invalid value for form 'policy-applicant'"), response.body());
      assertNotNull(
          processEngine.getTaskService().createTaskQuery().taskId(task.getId()).singleResult(),
          "task stays open after " + bad);
    }
    assertNull(processEngine.getRuntimeService().getVariable(pi, "amount"));
  }

  @Test
  void invalidJsonVariableIsRefused() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    HttpResponse<String> response =
        post(
            "bart",
            "/task/" + openTask(pi).getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"{not json\",\"type\":\"Json\"}}}");
    assertEquals(400, response.statusCode(), response.body());
    assertTrue(response.body().contains("is not valid JSON"), response.body());
  }

  @Test
  void startWithInvalidValueIsRefused() throws Exception {
    HttpResponse<String> refused =
        post(
            "bart",
            "/process-definition/key/policyTest/start",
            "{\"variables\":{\"note\":{\"value\":\"\",\"type\":\"String\"}}}");
    assertEquals(400, refused.statusCode(), refused.body());
    assertTrue(refused.body().contains("invalid value when starting 'policyTest'"), refused.body());
  }

  @Test
  void draftsAreNotValueChecked() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204,
        send(
            "bart",
            "POST",
            "/task/" + openTask(pi).getId() + "/localVariables",
            "{\"modifications\":{\"amount\":{\"value\":99,\"type\":\"Integer\"}}}"));
  }

  /**
   * A {@code completedBy} variable (platform API 3.2) is set by the engine from the user who
   * completes the form: a client that sends it is refused with 403 like any unlisted variable, and
   * the engine's value is the completing user's.
   */
  @Test
  void reviewerCannotWriteCompletedByVariableTheEngineSetsIt() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    Task review = openTask(pi);
    for (String forged : List.of("reviewerName", "reviewerId")) {
      HttpResponse<String> refused =
          post(
              "homer",
              "/task/" + review.getId() + "/complete",
              "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"},\""
                  + forged
                  + "\":{\"value\":\"Someone Else\",\"type\":\"String\"}}}");
      assertEquals(403, refused.statusCode(), refused.body());
      assertTrue(
          refused.body().contains("variable '" + forged + "' is not writable"), refused.body());
    }
    assertNull(processEngine.getRuntimeService().getVariable(pi, "reviewerName"));

    HttpResponse<String> accepted =
        post(
            "homer",
            "/task/" + review.getId() + "/complete",
            "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}");
    assertEquals(204, accepted.statusCode(), accepted.body());
    assertEquals("homer Test", historicVariable(pi, "reviewerName"));
    assertEquals("homer", historicVariable(pi, "reviewerId"));
  }

  /** Even a caller that bypasses the filter (the admin) cannot choose the completedBy value. */
  @Test
  void completedByVariableIgnoresAValueSentByTheAdmin() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    HttpResponse<String> response =
        post(
            "admin",
            "/task/" + openTask(pi).getId() + "/complete",
            "{\"variables\":{\"reviewerName\":{\"value\":\"Forged Name\",\"type\":\"String\"}}}");
    assertEquals(204, response.statusCode(), response.body());
    User admin =
        processEngine.getIdentityService().createUserQuery().userId("admin").singleResult();
    assertEquals(
        (admin.getFirstName() + " " + admin.getLastName()).trim(),
        historicVariable(pi, "reviewerName"));
  }

  private Object historicVariable(String processInstanceId, String name) {
    return processEngine
        .getHistoryService()
        .createHistoricVariableInstanceQuery()
        .processInstanceId(processInstanceId)
        .variableName(name)
        .singleResult()
        .getValue();
  }

  @Test
  void adminBypassesThePolicy() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    assertEquals(
        204,
        send(
            "admin",
            "PUT",
            "/process-instance/" + pi + "/variables/sendBackReason",
            "{\"value\":\"set by the backend\",\"type\":\"String\"}"));
    assertEquals(
        "set by the backend", processEngine.getRuntimeService().getVariable(pi, "sendBackReason"));
  }

  @Test
  void definitionWithoutPolicyFailsClosed() throws Exception {
    String pi = start("bart", "noPolicyTest", "{}");
    assertEquals(
        403,
        post(
                "bart",
                "/process-definition/key/noPolicyTest/start",
                "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}")
            .statusCode());
    String taskId = openTask(pi).getId();
    HttpResponse<String> refused =
        post(
            "bart",
            "/task/" + taskId + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertEquals(204, post("bart", "/task/" + taskId + "/complete", "{}").statusCode());
  }

  @Test
  void taskWithABareFormKeyGetsNoAllowlistEvenWhenThePolicyNamesIt() throws Exception {
    String pi = start("bart", "formRefTest", "{}");
    Task legacy = openTask(pi);
    assertEquals("FrLegacy", legacy.getTaskDefinitionKey());
    HttpResponse<String> refused =
        post(
            "bart",
            "/task/" + legacy.getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(refused.body().contains("not writable from form 'this task'"), refused.body());
  }

  @Test
  void formRefWithoutAPolicyEntryFailsClosed() throws Exception {
    String pi = start("bart", "formRefTest", "{}");
    assertEquals(
        204, post("bart", "/task/" + openTask(pi).getId() + "/complete", "{}").statusCode());
    Task unlisted = openTask(pi);
    assertEquals("FrUnlisted", unlisted.getTaskDefinitionKey());
    HttpResponse<String> refused =
        post(
            "bart",
            "/task/" + unlisted.getId() + "/complete",
            "{\"variables\":{\"note\":{\"value\":\"hi\",\"type\":\"String\"}}}");
    assertEquals(403, refused.statusCode(), refused.body());
    assertTrue(refused.body().contains("not writable from form 'unlisted-form'"), refused.body());
  }

  // Case number (platform API 3.2): policyTest's policy has caseNumber {prefix: PT, width: 6}.

  @Test
  void startMintsTheCaseNumberAsBusinessKeyAndVariable() throws Exception {
    String pi = start("bart", "policyTest", "{}");
    String businessKey =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(pi)
            .singleResult()
            .getBusinessKey();
    assertNotNull(businessKey);
    assertTrue(businessKey.matches("PT\\d{6}"), businessKey);
    assertEquals(businessKey, processEngine.getRuntimeService().getVariable(pi, "caseNumber"));
    assertEquals(
        businessKey,
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(pi)
            .singleResult()
            .getBusinessKey(),
        "history carries the minted key too");
  }

  @Test
  void processWithoutCaseNumberKeepsANullBusinessKey() throws Exception {
    String pi = start("admin", "noPolicyTest", "{}");
    assertNull(
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(pi)
            .singleResult()
            .getBusinessKey());
    assertNull(processEngine.getRuntimeService().getVariable(pi, "caseNumber"));
  }

  @Test
  void clientCannotSendABusinessKeyForAProcessWithACaseNumber() throws Exception {
    for (String body :
        List.of(
            "{\"businessKey\":\"PT999999\"}",
            "{\"BusinessKey\":\"PT999999\"}",
            "{\"businessKey\":\"\"}")) {
      HttpResponse<String> refused = post("bart", "/process-definition/key/policyTest/start", body);
      assertEquals(403, refused.statusCode(), body + ": " + refused.body());
      assertTrue(refused.body().contains("businessKey is set by the engine"), refused.body());
    }
    assertEquals(
        0,
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceBusinessKey("PT999999")
            .count());
    // An administrator may send one, but the engine's case number replaces it.
    String pi = start("admin", "policyTest", "{\"businessKey\":\"PT999999\"}");
    String key =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(pi)
            .singleResult()
            .getBusinessKey();
    assertTrue(key.matches("PT\\d{6}") && !key.equals("PT999999"), key);
  }

  @Test
  void clientCannotWriteTheCaseNumberVariable() throws Exception {
    HttpResponse<String> atStart =
        post(
            "bart",
            "/process-definition/key/policyTest/start",
            "{\"variables\":{\"caseNumber\":{\"value\":\"PT000001\",\"type\":\"String\"}}}");
    assertEquals(403, atStart.statusCode(), atStart.body());
    String pi = start("bart", "policyTest", "{}");
    HttpResponse<String> onCompletion =
        post(
            "bart",
            "/task/" + openTask(pi).getId() + "/complete",
            "{\"variables\":{\"caseNumber\":{\"value\":\"PT000001\",\"type\":\"String\"}}}");
    assertEquals(403, onCompletion.statusCode(), onCompletion.body());
  }

  @Test
  void parallelStartsGetDistinctCaseNumbers() throws Exception {
    int starts = 8;
    java.util.concurrent.ExecutorService pool =
        java.util.concurrent.Executors.newFixedThreadPool(starts);
    try {
      java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
      List<java.util.concurrent.Future<String>> futures = new java.util.ArrayList<>();
      for (int i = 0; i < starts; i++) {
        futures.add(
            pool.submit(
                () -> {
                  go.await();
                  return start("bart", "policyTest", "{}");
                }));
      }
      go.countDown();
      java.util.Set<String> keys = new java.util.HashSet<>();
      for (java.util.concurrent.Future<String> future : futures) {
        String pi = future.get(60, java.util.concurrent.TimeUnit.SECONDS);
        keys.add(
            processEngine
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(pi)
                .singleResult()
                .getBusinessKey());
      }
      assertEquals(starts, keys.size(), "distinct case numbers: " + keys);
    } finally {
      pool.shutdownNow();
    }
  }

  private String start(String user, String key, String body) throws Exception {
    HttpResponse<String> response = post(user, "/process-definition/key/" + key + "/start", body);
    assertEquals(200, response.statusCode(), response.body());
    String marker = "\"id\":\"";
    int at = response.body().indexOf(marker) + marker.length();
    return response.body().substring(at, response.body().indexOf('"', at));
  }

  private Task openTask(String processInstanceId) {
    return processEngine
        .getTaskService()
        .createTaskQuery()
        .processInstanceId(processInstanceId)
        .singleResult();
  }

  private HttpResponse<String> post(String user, String path, String body) throws Exception {
    return request(user, "POST", path, body);
  }

  private int send(String user, String method, String path, String body) throws Exception {
    return request(user, method, path, body).statusCode();
  }

  private HttpResponse<String> request(String user, String method, String path, String body)
      throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest" + path))
            .header("Authorization", "Bearer " + token(user))
            .header(BackofficeAccessFilter.INGRESS_HEADER, INGRESS_TOKEN)
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String token(String user) throws JOSEException {
    return token(user, ISSUER, "openregistry-rest-api");
  }

  private static String token(String user, String issuer, String audience) throws JOSEException {
    return token(user, user, issuer, audience);
  }

  private static String token(String subject, String user, String issuer, String audience)
      throws JOSEException {
    Instant now = Instant.now();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
            new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(issuer)
                .claim("preferred_username", user)
                .claim("azp", "openregistry-backoffice")
                .audience(audience)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .build());
    jwt.sign(new RSASSASigner(KEY));
    return jwt.serialize();
  }

  private void member(String userId, String groupId) {
    IdentityService identity = processEngine.getIdentityService();
    if (identity.createUserQuery().userId(userId).count() == 0) {
      User user = identity.newUser(userId);
      user.setFirstName(userId);
      user.setLastName("Test");
      user.setEmail(userId + "@example.test");
      identity.saveUser(user);
    }
    if (identity.createGroupQuery().groupId(groupId).count() == 0) {
      Group group = identity.newGroup(groupId);
      group.setName(groupId);
      identity.saveGroup(group);
    }
    if (identity.createGroupQuery().groupId(groupId).groupMember(userId).count() == 0) {
      identity.createMembership(userId, groupId);
    }
  }
}
