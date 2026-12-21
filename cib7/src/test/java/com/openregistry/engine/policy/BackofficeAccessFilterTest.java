package com.openregistry.engine.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.identity.Group;
import org.cibseven.bpm.engine.identity.User;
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
 * Back-office accounts against the real engine and filters: served only with a token issued to the
 * back-office client that came through the internal ingress, refused on every other call.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "camunda.bpm.job-execution.enabled=false",
      "camunda.bpm.generic-properties.properties.group-resource-whitelist-pattern=[a-zA-Z0-9_-]+",
      "camunda.bpm.generic-properties.properties.user-resource-whitelist-pattern=[a-zA-Z0-9_-]+",
      "app.backoffice.client-id=openregistry-backoffice",
      "app.backoffice.groups=civil-servant,openregistry-admin",
      "app.backoffice.ingress-token=test-ingress-token"
    })
@ActiveProfiles("test")
class BackofficeAccessFilterTest {

  private static final String ISSUER = "http://issuer.test/realms/openregistry";
  private static final String BACKOFFICE = "openregistry-backoffice";
  private static final String INGRESS = "test-ingress-token";
  private static final String PATH = "/process-definition?latestVersion=true";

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
    member("bart", "applicant");
    member("homer", "civil-servant");
    member("admin", "openregistry-admin");
  }

  @Test
  void aCivilServantThroughTheBackofficeIsServed() throws Exception {
    assertEquals(200, send(token("homer", BACKOFFICE), INGRESS).statusCode());
  }

  @Test
  void anApplicantIsServedWithoutTheBackoffice() throws Exception {
    assertEquals(200, send(token("bart", "openregistry-frontend"), null).statusCode());
  }

  @Test
  void aCivilServantWithACitizenPortalTokenIsRefusedEvenWithTheIngressToken() throws Exception {
    assertRefused(send(token("homer", "openregistry-frontend"), INGRESS));
    assertRefused(send(token("homer", "openregistry-mcp"), null));
    assertRefused(send(token("homer", null), INGRESS));
  }

  @Test
  void aBackofficeTokenOutsideTheInternalIngressIsRefused() throws Exception {
    assertRefused(send(token("homer", BACKOFFICE), null));
    assertRefused(send(token("homer", BACKOFFICE), "wrong-token"));
    assertRefused(send(token("homer", BACKOFFICE), ""));
  }

  @Test
  void anAdministratorOutsideTheBackofficeIsRefused() throws Exception {
    assertRefused(send(token("admin", "openregistry-frontend"), null));
    assertEquals(200, send(token("admin", BACKOFFICE), INGRESS).statusCode());
  }

  @Test
  void aCivilServantCannotCompleteAClaimedTaskFromOutside() throws Exception {
    assertRefused(
        sendTo("POST", "/task/any-task/complete", token("homer", "openregistry-frontend")));
  }

  private static void assertRefused(HttpResponse<String> response) {
    assertEquals(403, response.statusCode(), response.uri() + ": " + response.body());
    assertTrue(response.body().contains("only in the back office"), response.body());
  }

  private HttpResponse<String> send(String token, String ingress) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest" + PATH))
            .header("Authorization", "Bearer " + token)
            .GET();
    if (ingress != null) {
      request.header(BackofficeAccessFilter.INGRESS_HEADER, ingress);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> sendTo(String method, String path, String token) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/engine-rest" + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString("{}"))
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
