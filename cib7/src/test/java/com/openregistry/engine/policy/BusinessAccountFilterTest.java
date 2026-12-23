package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.identity.Group;
import org.cibseven.bpm.engine.identity.User;
import org.cibseven.bpm.engine.repository.ProcessDefinition;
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
 * The backend's service account against the real engine and filters: every call shape {@code
 * EngineClient} sends succeeds, and anything else, a variable outside its list, a wider grant, or a
 * token from another client is refused.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "camunda.bpm.generic-properties.properties.group-resource-whitelist-pattern=[a-zA-Z0-9_-]+",
      "camunda.bpm.generic-properties.properties.user-resource-whitelist-pattern=[a-zA-Z0-9_-]+",
      "app.business-account.group=openregistry-business",
      "app.business-account.client-id=openregistry-business"
    })
@ActiveProfiles("test")
class BusinessAccountFilterTest {

  private static final String ISSUER = "http://issuer.test/realms/openregistry";
  private static final String ACCOUNT = "service-account-openregistry-business";
  private static final String CLIENT = "openregistry-business";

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
    processEngine.getIdentityService().clearAuthentication();
    member(ACCOUNT, "openregistry-business");
    member("bart", "applicant");
    member("homer", "civil-servant");
    member("marge", "civil-servant");
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("businessAccountTest")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("business-account-test")
          .addClasspathResource("authz/business-account-test.bpmn")
          .deploy();
    }
  }

  @Test
  void everyCallTheBackendMakesSucceeds() throws Exception {
    ProcessDefinition definition = definition();
    assertOk(call("GET", "/process-definition?latestVersion=true", ""));
    assertOk(call("GET", "/process-definition/" + definition.getId(), ""));
    assertOk(call("GET", "/process-definition/" + definition.getId() + "/xml", ""));
    HttpResponse<String> resources =
        call("GET", "/deployment/" + definition.getDeploymentId() + "/resources", "");
    assertOk(resources);
    String resourceId = firstId(resources.body());
    assertOk(
        call(
            "GET",
            "/deployment/" + definition.getDeploymentId() + "/resources/" + resourceId + "/data",
            ""));
    assertOk(call("GET", "/incident?firstResult=0&maxResults=10", ""));

    String pi = assistedStart();
    assertOk(call("GET", "/process-instance/" + pi, ""));
    HttpResponse<String> found =
        call("POST", "/process-instance", "{\"processDefinitionKey\":\"businessAccountTest\"}");
    assertOk(found);
    assertTrue(found.body().contains(pi), found.body());

    HttpResponse<String> waits =
        call(
            "GET",
            "/event-subscription?eventType=message&eventName=PaymentReceived&processInstanceId="
                + pi,
            "");
    assertOk(waits);
    assertTrue(waits.body().contains(pi), waits.body());
    assertOk(
        call(
            "POST",
            "/message",
            "{\"messageName\":\"PaymentReceived\",\"processInstanceId\":\""
                + pi
                + "\",\"processVariables\":{\"paymentReceived\":{\"value\":true,\"type\":"
                + "\"Boolean\"},\"paidAmount\":{\"value\":12.5,\"type\":\"Double\"}}}"));
    assertEquals(true, processEngine.getRuntimeService().getVariable(pi, "paymentReceived"));

    String signed = assistedStart();
    assertOk(
        message(
            signed,
            "\"testConfirmations\":{\"value\":\"{\\\"p1\\\":{}}\",\"type\":\"Json\"},"
                + "\"rejectedByTester\":{\"value\":true,\"type\":\"Boolean\"},"
                + "\"sendBackReason\":{\"value\":\"no\",\"type\":\"String\"}"));
    assertEquals(true, processEngine.getRuntimeService().getVariable(signed, "rejectedByTester"));
    assertEquals("no", processEngine.getRuntimeService().getVariable(signed, "sendBackReason"));
    assertOk(
        call(
            "GET",
            "/process-instance/" + signed + "/variables/testConfirmations?deserializeValue=false",
            ""));

    assertOk(put(pi, "initiator", "{\"value\":\"bart\",\"type\":\"String\"}"));
    HttpResponse<String> tasks =
        call("POST", "/task", "{\"processInstanceId\":\"" + pi + "\",\"assignee\":\"person:p-1\"}");
    assertOk(tasks);
    String taskId = firstId(tasks.body());
    assertOk(call("POST", "/task/" + taskId + "/assignee", "{\"userId\":\"bart\"}"));
    assertEquals(
        "bart",
        processEngine
            .getTaskService()
            .createTaskQuery()
            .taskId(taskId)
            .singleResult()
            .getAssignee());

    assertOk(
        call(
            "GET",
            "/authorization/count?type=1&userIdIn=bart&resourceType=8&resourceId=" + pi,
            ""));
    assertOk(call("POST", "/authorization/create", grant("8", pi, "[\"READ\"]", "")));

    String draft = assistedStart();
    assertOk(
        call(
            "DELETE",
            "/process-instance/" + draft + "?skipCustomListeners=true&skipIoMappings=true",
            ""));
  }

  @Test
  void callsTheBackendDoesNotMakeAreRefused() throws Exception {
    ProcessDefinition definition = definition();
    assertRefused(
        call("DELETE", "/process-definition/" + definition.getId(), ""),
        "is not an engine call the backend makes");
    assertRefused(
        call("DELETE", "/deployment/" + definition.getDeploymentId() + "?cascade=true", ""),
        "is not an engine call the backend makes");
    assertRefused(
        call("POST", "/deployment/create", "--boundary\r\nContent-Disposition: form-data\r\n"),
        "POST /deployment/create is not an engine call the backend makes");
    assertRefused(call("GET", "/user", ""), "is not an engine call the backend makes");
    assertRefused(
        call("GET", "/history/process-instance", ""), "is not an engine call the backend makes");
    String pi = assistedStart();
    assertRefused(
        call("PUT", "/process-instance/" + pi + "/suspended", "{\"suspended\":true}"),
        "is not an engine call the backend makes");
    assertRefused(
        call("POST", "/process-instance/" + pi + "/modification", "{\"instructions\":[]}"),
        "is not an engine call the backend makes");
  }

  @Test
  void variablesTheBackendDoesNotWriteAreRefused() throws Exception {
    String pi = assistedStart();
    assertRefused(
        put(pi, "decision", "{\"value\":\"approve\",\"type\":\"String\"}"),
        "variable 'decision' is not written by the backend");
    assertRefused(
        call(
            "POST",
            "/message",
            "{\"messageName\":\"PaymentReceived\",\"processInstanceId\":\""
                + pi
                + "\",\"processVariables\":{\"decision\":{\"value\":\"approve\",\"type\":"
                + "\"String\"}}}"),
        "variable 'decision' is not written by the backend");
    assertRefused(
        call("POST", "/message", "{\"messageName\":\"PaymentReceived\",\"all\":true}"),
        "a message may not carry 'all'");
    assertRefused(
        call("POST", "/message", "{\"messageName\":\"PaymentReceived\"}"),
        "a message must name its process instance");
    assertRefused(
        call(
            "POST",
            "/process-definition/key/businessAccountTest/start",
            "{\"variables\":{\"decision\":{\"value\":\"approve\",\"type\":\"String\"}}}"),
        "a start may not write variable 'decision'");
    assertRefused(
        call(
            "POST",
            "/process-definition/key/businessAccountTest/start",
            "{\"variables\":{},\"skipCustomListeners\":true}"),
        "a start may not set 'skipCustomListeners'");
    assertNull(processEngine.getRuntimeService().getVariable(pi, "decision"));
    assertEquals(
        1,
        processEngine
            .getRuntimeService()
            .createEventSubscriptionQuery()
            .processInstanceId(pi)
            .count(),
        "the case still waits for its payment");
  }

  @Test
  void onlyAUsersReadGrantOnOneCaseMayBeCreated() throws Exception {
    String pi = assistedStart();
    String narrowOnly = "only a user's READ grant on one case may be created";
    for (String wider :
        List.of(
            grant("8", "*", "[\"READ\"]", ""),
            grant("8", pi, "[\"ALL\"]", ""),
            grant("8", pi, "[\"READ\",\"UPDATE\"]", ""),
            grant("6", pi, "[\"READ\"]", ""),
            grant("4", "*", "[\"ALL\"]", ""),
            grantTo("*", "1", pi),
            grantTo("*", "0", pi))) {
      assertRefused(call("POST", "/authorization/create", wider), narrowOnly);
    }
    assertRefused(
        call(
            "POST",
            "/authorization/create",
            grant("8", pi, "[\"READ\"]", ",\"groupId\":\"applicant\"")),
        "a grant may not set 'groupId'");
    for (String user : List.of("bart", "*")) {
      assertEquals(
          0,
          processEngine
              .getAuthorizationService()
              .createAuthorizationQuery()
              .userIdIn(user)
              .resourceId(pi)
              .count(),
          user);
    }
  }

  @Test
  void anOwnerOrTaskIsMovedOnlyFromAPersonWithoutAnAccount() throws Exception {
    String pi = assistedStart();
    String taskId = paidTask(pi);
    assertRefused(
        call("POST", "/task/" + taskId + "/assignee", "{\"userId\":\"*\"}"),
        "a task may only be assigned to one user");
    assertRefused(
        call(
            "POST",
            "/task/" + taskId + "/assignee",
            "{\"userId\":\"bart\",\"groupId\":\"applicant\"}"),
        "a task may only be assigned to one user");
    assertOk(put(pi, "initiator", "{\"value\":\"bart\",\"type\":\"String\"}"));
    assertOk(call("POST", "/task/" + taskId + "/assignee", "{\"userId\":\"bart\"}"));

    assertRefused(
        put(pi, "initiator", "{\"value\":\"homer\",\"type\":\"String\"}"),
        "only a person's case may be given an owner");
    assertRefused(
        call("POST", "/task/" + taskId + "/assignee", "{\"userId\":\"homer\"}"),
        "only a person's task may be assigned");
    assertEquals("bart", processEngine.getRuntimeService().getVariable(pi, "initiator"));
    assertEquals(
        "bart",
        processEngine
            .getTaskService()
            .createTaskQuery()
            .taskId(taskId)
            .singleResult()
            .getAssignee());
  }

  @Test
  void anUnassignedReviewTaskIsClaimedOnlyForAMemberOfItsGroup() throws Exception {
    String review = reviewTask();
    for (String body : List.of("{\"userId\":\"*\"}", "{\"userId\":\"homer\",\"x\":1}", "{}")) {
      assertRefused(
          call("POST", "/task/" + review + "/claim", body),
          "a task may only be claimed for one user");
    }
    assertRefused(
        call("POST", "/task/" + review + "/claim", "{\"userId\":\"bart\"}"),
        "a task may only be claimed for a member of its reviewer group");
    assertNull(
        processEngine
            .getTaskService()
            .createTaskQuery()
            .taskId(review)
            .singleResult()
            .getAssignee());

    assertOk(call("POST", "/task/" + review + "/claim", "{\"userId\":\"homer\"}"));
    assertRefused(
        call("POST", "/task/" + review + "/claim", "{\"userId\":\"marge\"}"),
        "only an unassigned task may be claimed");
    assertEquals(
        "homer",
        processEngine
            .getTaskService()
            .createTaskQuery()
            .taskId(review)
            .singleResult()
            .getAssignee());

    String pi = assistedStart();
    String owners = paidTask(pi);
    assertRefused(
        call("POST", "/task/" + owners + "/claim", "{\"userId\":\"homer\"}"),
        "only an unassigned task may be claimed");
  }

  @Test
  void eachVariableIsWrittenOnlyTheWayTheBackendWritesIt() throws Exception {
    String pi = assistedStart();
    assertRefused(
        put(pi, "paymentReceived", "{\"value\":true,\"type\":\"Boolean\"}"),
        "variable 'paymentReceived' is not written by the backend");
    assertRefused(
        put(pi, "sentToTest", "{\"value\":true,\"type\":\"Boolean\"}"),
        "variable 'sentToTest' is not written by the backend");
    for (String name : List.of("testConfirmations", "rejectedByTester", "sendBackReason")) {
      assertRefused(
          put(pi, name, "{\"value\":\"x\",\"type\":\"String\"}"),
          "variable '" + name + "' is not written by the backend");
    }
    assertRefused(
        message(pi, "\"initiator\":{\"value\":\"bart\",\"type\":\"String\"}"),
        "variable 'initiator' is not written by the backend");
    assertNull(processEngine.getRuntimeService().getVariable(pi, "paymentReceived"));
    assertEquals("person:p-1", processEngine.getRuntimeService().getVariable(pi, "initiator"));
  }

  @Test
  void anotherSpellingOfAPathOrABodyIsRefusedToo() throws Exception {
    String pi = assistedStart();
    assertRefused(
        call(
            "PUT",
            "/engine/default/process-instance/" + pi + "/variables/decision",
            "{\"value\":\"approve\",\"type\":\"String\"}"),
        "variable 'decision' is not written by the backend");
    assertRefused(
        call("POST", "/message/", "{\"messageName\":\"PaymentReceived\",\"all\":true}"),
        "a message may not carry 'all'");
    assertRefused(
        call(
            "POST",
            "/message",
            "{\"messageName\":\"PaymentReceived\",\"processInstanceId\":\""
                + pi
                + "\",\"processInstanceId\":\"other\"}"),
        "request body is not valid JSON");
    assertNull(processEngine.getRuntimeService().getVariable(pi, "decision"));
  }

  @Test
  void aBusinessGroupMemberWithAnotherClientsTokenIsRefused() throws Exception {
    assertOk(call("GET", "/process-definition?latestVersion=true", ""));
    HttpResponse<String> refused =
        send(
            "GET",
            "/process-definition?latestVersion=true",
            "",
            token(ACCOUNT, "openregistry-spa"));
    assertRefused(refused, "group is reserved for the backend's account");
    member("otto", "openregistry-business");
    assertRefused(
        send("GET", "/process-definition?latestVersion=true", "", token("otto", null)),
        "group is reserved for the backend's account");
  }

  private String assistedStart() throws Exception {
    HttpResponse<String> started =
        call(
            "POST",
            "/process-definition/key/businessAccountTest/start",
            "{\"variables\":{\"onBehalfOf\":{\"value\":\"person:p-1\",\"type\":\"String\"},"
                + "\"assistedBy\":{\"value\":\"homer\",\"type\":\"String\"},"
                + "\"applicantCode\":{\"value\":\"ABC12345678\",\"type\":\"String\"},"
                + "\"personSnapshot\":{\"value\":\"{}\",\"type\":\"Json\"}}}");
    assertOk(started);
    return firstId(started.body());
  }

  /** An open review task for the civil-servant group, started by an applicant. */
  @Test
  void aTaskOutsideTheReviewerGroupsIsNotClaimedEvenForAReviewer() throws Exception {
    for (String key : List.of("businessOtherGroupTest", "businessNoGroupTest")) {
      String task = taskOf(key);
      assertRefused(
          call("POST", "/task/" + task + "/claim", "{\"userId\":\"homer\"}"),
          "a task may only be claimed for a member of its reviewer group");
      assertNull(
          processEngine
              .getTaskService()
              .createTaskQuery()
              .taskId(task)
              .singleResult()
              .getAssignee());
    }
  }

  private String reviewTask() {
    return taskOf("businessReviewTest");
  }

  private String taskOf(String processKey) {
    String pi = processEngine.getRuntimeService().startProcessInstanceByKey(processKey).getId();
    return processEngine
        .getTaskService()
        .createTaskQuery()
        .processInstanceId(pi)
        .singleResult()
        .getId();
  }

  /** Pays the case so it reaches its task, as the payment callback does. */
  private String paidTask(String pi) throws Exception {
    assertOk(message(pi, "\"paymentReceived\":{\"value\":true,\"type\":\"Boolean\"}"));
    HttpResponse<String> tasks =
        call("POST", "/task", "{\"processInstanceId\":\"" + pi + "\",\"assignee\":\"person:p-1\"}");
    assertOk(tasks);
    return firstId(tasks.body());
  }

  private HttpResponse<String> message(String pi, String variables) throws Exception {
    return call(
        "POST",
        "/message",
        "{\"messageName\":\"PaymentReceived\",\"processInstanceId\":\""
            + pi
            + "\",\"processVariables\":{"
            + variables
            + "}}");
  }

  private static String grantTo(String userId, String type, String resourceId) {
    return "{\"type\":"
        + type
        + ",\"permissions\":[\"READ\"],\"userId\":\""
        + userId
        + "\",\"resourceType\":8,\"resourceId\":\""
        + resourceId
        + "\"}";
  }

  private ProcessDefinition definition() {
    return processEngine
        .getRepositoryService()
        .createProcessDefinitionQuery()
        .processDefinitionKey("businessAccountTest")
        .latestVersion()
        .singleResult();
  }

  private static String grant(
      String resourceType, String resourceId, String permissions, String extra) {
    return "{\"type\":1,\"permissions\":"
        + permissions
        + ",\"userId\":\"bart\",\"resourceType\":"
        + resourceType
        + ",\"resourceId\":\""
        + resourceId
        + "\""
        + extra
        + "}";
  }

  private static String firstId(String body) {
    Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
    assertTrue(m.find(), body);
    return m.group(1);
  }

  private static void assertOk(HttpResponse<String> response) {
    assertTrue(
        response.statusCode() >= 200 && response.statusCode() < 300,
        response.request().method()
            + " "
            + response.uri()
            + ": "
            + response.statusCode()
            + " "
            + response.body());
  }

  private static void assertRefused(HttpResponse<String> response, String message) {
    assertEquals(403, response.statusCode(), response.uri() + ": " + response.body());
    assertTrue(response.body().contains(message), response.body());
  }

  private HttpResponse<String> put(String pi, String name, String body) throws Exception {
    return call("PUT", "/process-instance/" + pi + "/variables/" + name, body);
  }

  private HttpResponse<String> call(String method, String path, String body) throws Exception {
    return send(method, path, body, token(ACCOUNT, CLIENT));
  }

  private HttpResponse<String> send(String method, String path, String body, String token)
      throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest" + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String token(String user, String authorizedParty) throws JOSEException {
    Instant now = Instant.now();
    JWTClaimsSet.Builder claims =
        new JWTClaimsSet.Builder()
            .subject(user)
            .issuer(ISSUER)
            .claim("preferred_username", user)
            .audience("openregistry-rest-api")
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plusSeconds(300)));
    if (authorizedParty != null) {
      claims.claim("azp", authorizedParty);
    }
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
            claims.build());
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
