package com.openregistry.backend.certificates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.openregistry.backend.engine.EngineClient;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The anonymous certificate check through the real filter chains, against an in-process registry:
 * only the public fields, one answer for every token that opens nothing, an outage kept apart from
 * it, and no token in the logs.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CertificateVerificationControllerTest {

  private static final String TOKEN = "Zk3-uQ_9bXv0LmT7rYpAeg";
  private static final StubRegistry REGISTRY = new StubRegistry();

  private final ObjectMapper json = new ObjectMapper();
  private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
  private final Logger ours = (Logger) LoggerFactory.getLogger("com.openregistry.backend");
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private Level previousLevel;

  @Autowired MockMvc mvc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @DynamicPropertySource
  static void registry(DynamicPropertyRegistry properties) {
    properties.add("app.registry.url", REGISTRY::url);
    properties.add("app.registry.backend-token", () -> "test-registry-token");
  }

  @AfterAll
  static void stop() {
    REGISTRY.close();
  }

  @BeforeEach
  void setUp() {
    REGISTRY.reset();
    previousLevel = ours.getLevel();
    ours.setLevel(Level.DEBUG);
    logs.start();
    root.addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    root.detachAppender(logs);
    ours.setLevel(previousLevel);
  }

  private MockHttpServletResponse check(String token) throws Exception {
    return mvc.perform(get("/api/public/certificates/{token}", token)).andReturn().getResponse();
  }

  private static String entry(String status, String withdrawnOn) {
    return "{\"status\":\""
        + status
        + "\",\"serviceKey\":\"vehicleRegistration\",\"number\":\"EE12345678\","
        + "\"subject\":\"Skoda Octavia, VIN TMBJC23456789012X\",\"issuedOn\":\"2026-12-01\","
        + "\"withdrawnOn\":"
        + withdrawnOn
        + ",\"rosetteSeed\":\"pi-1\"}";
  }

  @Test
  void aValidCertificateAnswersItsSevenFieldsWithoutSignIn() throws Exception {
    REGISTRY.answer("verify_certificate", 200, entry("valid", "null"));

    MockHttpServletResponse response = check(TOKEN);

    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(json.readTree(response.getContentAsString()))
        .isEqualTo(json.readTree(entry("valid", "null")));
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
    assertThat(REGISTRY.calls)
        .containsExactly(
            new StubRegistry.Call("verify_certificate", "{\"token\":\"" + TOKEN + "\"}"));
  }

  @Test
  void aWithdrawnCertificateIsAnAnswerWithoutTheReasonOrWhoWithdrewIt() throws Exception {
    String entry = entry("withdrawn", "\"2026-12-20\"");
    REGISTRY.answer(
        "verify_certificate",
        200,
        entry.replaceFirst(
            "}$",
            ",\"withdrawnBy\":\"homer\",\"withdrawnReason\":\"Forged papers\","
                + "\"token\":\"x\",\"caseId\":\"pi-1\"}"));

    MockHttpServletResponse response = check(TOKEN);

    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    JsonNode body = json.readTree(response.getContentAsString());
    assertThat(body).isEqualTo(json.readTree(entry));
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "x",
        "EE12345678",
        "Zk3-uQ_9bXv0LmT7rYpAe",
        "Zk3-uQ_9bXv0LmT7rYpAegg",
        "Zk3-uQ_9bXv0LmT7rYpAe.",
        "Zk3-uQ_9bXv0LmT7rYpAeõ",
        "Zk3-uQ_9bXv0LmT7rYpAe "
      })
  void aMalformedTokenAnswersExactlyAsAnUnknownOne(String malformed) throws Exception {
    MockHttpServletResponse unknown = check(TOKEN);
    assertThat(unknown.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
    assertThat(json.readTree(unknown.getContentAsString()).path("code").asString())
        .isEqualTo("not_found");
    assertThat(REGISTRY.calls).hasSize(1);

    MockHttpServletResponse refused = check(malformed);

    assertThat(refused.getStatus()).isEqualTo(unknown.getStatus());
    assertThat(refused.getContentAsString()).isEqualTo(unknown.getContentAsString());
    assertThat(refused.getContentType()).isEqualTo(unknown.getContentType());
    assertThat(refused.getHeaders("Cache-Control"))
        .isEqualTo(unknown.getHeaders("Cache-Control"))
        .containsExactly("no-store");
    assertThat(REGISTRY.calls).as("the registry is not asked").hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"Zk3-uQ_9bXv0LmT7rYpAe;", "Zk3-uQ_9%2FXv0LmT7rYpAeg", "Zk3-uQ_9%25Xv0LmT7rYpAe"})
  void aPathTheFirewallRefusesNeverReachesTheRegistry(String encoded) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(get(URI.create("/api/public/certificates/" + encoded)))
            .andReturn()
            .getResponse();

    assertThat(response.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
    assertThat(response.getContentAsString()).isEmpty();
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aRegistryThatFailsIsAnOutageAndSaysNothingAboutValidity() throws Exception {
    REGISTRY.answer("verify_certificate", 500, "{\"message\":\"boom\"}");

    MockHttpServletResponse response = check(TOKEN);

    assertThat(response.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
    JsonNode body = json.readTree(response.getContentAsString());
    assertThat(body.path("code").asString()).isEqualTo("registry_unavailable");
    assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message");
    assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
  }

  @Test
  void noAnswerPutsTheTokenInTheLogs() throws Exception {
    REGISTRY.answer("verify_certificate", 200, entry("valid", "null"));
    check(TOKEN);
    REGISTRY.answer("verify_certificate", 404, StubRegistry.NOT_FOUND);
    check(TOKEN);
    check(TOKEN + "x");
    REGISTRY.answer("verify_certificate", 400, "{\"message\":\"" + TOKEN + "\"}");
    check(TOKEN);
    REGISTRY.answer("verify_certificate", 500, "{\"message\":\"" + TOKEN + "\"}");
    check(TOKEN);
    mvc.perform(get("/api/public/certificates/{token}/more", TOKEN));

    assertThat(logs.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .contains(
            "Registry function verify_certificate answered 500",
            "Not found GET /api/public/certificates/*/*");
    List<String> written =
        logs.list.stream()
            .map(
                event ->
                    event.getFormattedMessage()
                        + (event.getThrowableProxy() == null
                            ? ""
                            : ThrowableProxyUtil.asString(event.getThrowableProxy())))
            .toList();
    assertThat(written).noneMatch(text -> text.contains(TOKEN));
  }
}
