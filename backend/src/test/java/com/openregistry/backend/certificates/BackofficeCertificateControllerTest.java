package com.openregistry.backend.certificates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseBusyException;
import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * Reading and withdrawing a case's certificate through the real filter chains, against an
 * in-process registry: only a civil servant in the back office, never on their own case, and under
 * the username of their token.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class BackofficeCertificateControllerTest {

  private static final StubRegistry REGISTRY = new StubRegistry();
  private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
  private static final String VALID =
      "{\"number\":\"EE12345678\",\"subject\":\"Skoda\",\"issuedOn\":\"2026-12-01\","
          + "\"status\":\"valid\",\"withdrawnAt\":null,\"withdrawnBy\":null,"
          + "\"withdrawnReason\":null}";
  private static final String WITHDRAWN =
      "{\"number\":\"EE12345678\",\"subject\":\"Skoda\",\"issuedOn\":\"2026-12-01\","
          + "\"status\":\"withdrawn\",\"withdrawnAt\":\"2026-12-20T10:00:00+00:00\","
          + "\"withdrawnBy\":\"homer\",\"withdrawnReason\":\"Issued in error\"}";

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired JdbcTemplate jdbc;
  @Autowired ApplicationEvents events;
  @MockitoSpyBean CaseLock lock;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final ObjectMapper json = new ObjectMapper();
  private CaseFixtures fixtures;
  private String caseId;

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
    REGISTRY.answer("get_certificate", 200, VALID);
    REGISTRY.answer("withdraw_certificate", 200, WITHDRAWN);
    fixtures = new CaseFixtures(ingest, json);
    caseId = "pi-" + UUID.randomUUID();
    fixtures.start(caseId, "testCases", "bart", T0).apply();
  }

  private static RequestPostProcessor token(String name, String client, String... roles) {
    return jwt()
        .jwt(
            j ->
                j.subject("0b7c2a5e-sub-of-" + name)
                    .claim("preferred_username", name)
                    .claim("azp", client)
                    .claim("realm_access", Map.of("roles", List.of(roles))))
        .authorities(new RealmRoleAuthorities());
  }

  private static RequestPostProcessor staff(String name, String... roles) {
    return Backoffice.through(token(name, Backoffice.CLIENT, roles));
  }

  private static RequestPostProcessor homer() {
    return staff("homer", "civil-servant", "applicant");
  }

  private ResultActions read(String id, RequestPostProcessor caller) throws Exception {
    return mvc.perform(get("/api/backoffice/cases/{id}/certificate", id).with(caller));
  }

  private ResultActions withdraw(String id, String body, RequestPostProcessor caller)
      throws Exception {
    return mvc.perform(
        post("/api/backoffice/cases/{id}/certificate/withdrawal", id)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
            .with(caller));
  }

  private static String reason(String text) {
    return new ObjectMapper().writeValueAsString(Map.of("reason", text));
  }

  @Test
  void aCivilServantReadsTheCertificateOfACase() throws Exception {
    read(caseId, homer()).andExpect(status().isOk()).andExpect(content().json(VALID));

    assertThat(REGISTRY.calls)
        .containsExactly(
            new StubRegistry.Call("get_certificate", "{\"case_id\":\"" + caseId + "\"}"));
  }

  @Test
  void aWithdrawalIsRecordedUnderTheTokensUsernameWhateverTheBodySays() throws Exception {
    withdraw(
            caseId,
            "{\"reason\":\" Issued in error \",\"withdrawnBy\":\"mallory\",\"by\":\"mallory\"}",
            homer())
        .andExpect(status().isOk())
        .andExpect(content().json(WITHDRAWN));

    assertThat(REGISTRY.calls).hasSize(1);
    assertThat(json.readTree(REGISTRY.calls.get(0).body()))
        .isEqualTo(
            json.readTree(
                "{\"case_id\":\""
                    + caseId
                    + "\",\"by\":\"homer\",\"reason\":\"Issued in error\"}"));
  }

  @Test
  void withoutATokenBothAre401() throws Exception {
    mvc.perform(get("/api/backoffice/cases/{id}/certificate", caseId))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(
            post("/api/backoffice/cases/{id}/certificate/withdrawal", caseId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(reason("r")))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void onlyACivilServantMayUseThem() throws Exception {
    for (RequestPostProcessor caller :
        List.of(
            staff("bart", "applicant"),
            staff("admin", "openregistry-admin"),
            staff("lisa", "statistics-viewer"))) {
      read(caseId, caller)
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      withdraw(caseId, reason("r"), caller)
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
    }
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aCivilServantOutsideTheBackOfficeIsRefused() throws Exception {
    for (RequestPostProcessor caller :
        List.of(
            token("homer", Backoffice.CLIENT, "civil-servant", "applicant"),
            Backoffice.through(
                token("homer", "openregistry-frontend", "civil-servant", "applicant")))) {
      read(caseId, caller)
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      withdraw(caseId, reason("r"), caller)
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
    }
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aCivilServantCannotWithdrawTheCertificateOfTheirOwnCase() throws Exception {
    String own = "pi-" + UUID.randomUUID();
    fixtures.start(own, "testCases", "homer", T0).apply();

    withdraw(own, reason("r"), homer())
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("own_case"));

    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aCivilServantWhoStartedTheCaseAtTheDeskIsNotItsApplicant() throws Exception {
    String assisted = "pi-" + UUID.randomUUID();
    fixtures
        .start(assisted, "testCases", "service-account", T0)
        .data("onBehalfOf", "\"bart\"")
        .data("assistedBy", "\"homer\"")
        .apply();

    withdraw(assisted, reason("r"), homer()).andExpect(status().isOk());

    assertThat(REGISTRY.calls).hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"reason\":null}", "{\"reason\":\"\"}", "{\"reason\":\" \\n \"}"})
  void anEmptyReasonIsRefused(String body) throws Exception {
    withdraw(caseId, body, homer())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_reason"));
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aReasonIsAtMost500Characters() throws Exception {
    withdraw(caseId, reason("x".repeat(501)), homer())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_reason"));
    withdraw(caseId, reason("a\0b"), homer())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_reason"));
    assertThat(REGISTRY.calls).isEmpty();

    withdraw(caseId, reason("\uD83D\uDCC4".repeat(500)), homer()).andExpect(status().isOk());
  }

  private List<Map<String, Object>> notifications() {
    return jdbc.queryForList("select * from notifications where process_instance_id = ?", caseId);
  }

  private long changes() {
    return events.stream(CaseChanged.class)
        .filter(c -> c.processInstanceId().equals(caseId))
        .count();
  }

  @Test
  void aWithdrawalTellsTheApplicantWithoutTheReasonOrTheCivilServant() throws Exception {
    long before = changes();
    withdraw(caseId, reason("Issued in error"), homer()).andExpect(status().isOk());

    assertThat(notifications()).hasSize(1);
    Map<String, Object> notification = notifications().getFirst();
    assertThat(notification)
        .containsEntry("kind", "certificate_withdrawn")
        .containsEntry("source_id", "withdrawal");
    assertThat(notification.toString()).doesNotContain("Issued in error").doesNotContain("homer");
    assertThat(changes()).isEqualTo(before + 1);
    mvc.perform(
            get("/api/notifications")
                .with(token("bart", "openregistry-frontend", "applicant"))
                .param("processInstanceId", caseId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].kind").value("certificate_withdrawn"));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 404, 409, 500})
  void aRefusedWithdrawalLeavesNoNotification(int registerStatus) throws Exception {
    REGISTRY.answer("withdraw_certificate", registerStatus, "{\"message\":\"withdrawn\"}");
    long before = changes();

    withdraw(caseId, reason("r"), homer())
        .andExpect(result -> assertThat(result.getResponse().getStatus()).isGreaterThan(399));

    assertThat(REGISTRY.calls).hasSize(1);
    assertThat(notifications()).isEmpty();
    assertThat(changes()).isEqualTo(before);
  }

  @Test
  void aSecondWithdrawalIsAConflict() throws Exception {
    REGISTRY.answer("withdraw_certificate", 409, "{\"message\":\"withdrawn\"}");

    withdraw(caseId, reason("again"), homer())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("already_withdrawn"));
  }

  @Test
  void aCaseWithoutACertificateAndAnUnknownCaseAreTheSame404() throws Exception {
    REGISTRY.answer("get_certificate", 404, StubRegistry.NOT_FOUND);
    REGISTRY.answer("withdraw_certificate", 404, StubRegistry.NOT_FOUND);
    String none =
        read(caseId, homer())
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("not_found"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    withdraw(caseId, reason("r"), homer())
        .andExpect(status().isNotFound())
        .andExpect(content().string(none));
    REGISTRY.calls.clear();

    for (String unknown : List.of("pi-unknown", "bad id")) {
      read(unknown, homer()).andExpect(status().isNotFound()).andExpect(content().string(none));
      withdraw(unknown, reason("r"), homer())
          .andExpect(status().isNotFound())
          .andExpect(content().string(none));
    }
    assertThat(REGISTRY.calls).isEmpty();
  }

  @Test
  void aRegistryThatFailsIsAnOutage() throws Exception {
    REGISTRY.answer("get_certificate", 500, "{\"message\":\"boom\"}");
    REGISTRY.answer("withdraw_certificate", 500, "{\"message\":\"boom\"}");

    read(caseId, homer())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("registry_unavailable"));
    withdraw(caseId, reason("r"), homer())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("registry_unavailable"));
  }

  @Test
  void aWithdrawalIsRefusedWhileTooManyCasesAreLocked() throws Exception {
    doThrow(new CaseBusyException()).when(lock).hold(eq(caseId), any());

    withdraw(caseId, reason("r"), homer())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("case_busy"));

    assertThat(REGISTRY.calls).noneMatch(call -> call.toString().contains("withdraw_certificate"));
  }
}
