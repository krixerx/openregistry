package com.openregistry.backend.persons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The assisted start through the real filter chains: civil servants only, the person re-read from
 * the registry, contacts required, and the owner resolved from the account link.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BackofficeCasesControllerTest {

  private static final String BART_ID = "e698078e-6cd0-4ae0-804a-19138936165a";
  private static final StubPatchbay PATCHBAY = start();

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private final ObjectMapper json = new ObjectMapper();

  private static StubPatchbay start() {
    try {
      return new StubPatchbay();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void patchbay(DynamicPropertyRegistry properties) {
    properties.add("app.patchbay.url", PATCHBAY::url);
    properties.add("app.patchbay.api-key", () -> "test-patchbay-key");
    properties.add("app.persons.writes", () -> "true");
  }

  @AfterAll
  static void stop() {
    PATCHBAY.close();
  }

  @BeforeEach
  void setUp() {
    PATCHBAY.reset();
    jdbc.update("delete from account_link where personal_code = '39001010001'");
    when(engine.latestProcessDefinitions())
        .thenReturn(
            List.of(
                json.readTree(
                    "{\"id\":\"vehicleRegistration:1:a\",\"key\":\"vehicleRegistration\","
                        + "\"name\":\"Vehicle\",\"version\":1,\"suspended\":false}"),
                json.readTree(
                    "{\"id\":\"old:1:b\",\"key\":\"oldService\",\"version\":1,"
                        + "\"suspended\":true}")));
    when(engine.startProcess(anyString(), anyMap(), anyMap(), any())).thenReturn("pi-new");
  }

  private static RequestPostProcessor user(String name, String role) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.subject("sub-of-" + name)
                        .claim("preferred_username", name)
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(role))))
            .authorities(new RealmRoleAuthorities()));
  }

  private static MockHttpServletRequestBuilder start(String body) {
    return post("/api/backoffice/cases").contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static final String BART_START =
      "{\"serviceKey\":\"vehicleRegistration\",\"personalCode\":\"39001010001\"}";

  @SuppressWarnings("unchecked")
  private Map<String, String> startedStrings() {
    ArgumentCaptor<Map<String, String>> strings = ArgumentCaptor.forClass(Map.class);
    verify(engine).startProcess(eq("vehicleRegistration"), strings.capture(), anyMap(), any());
    return strings.getValue();
  }

  @SuppressWarnings("unchecked")
  private JsonNode startedSnapshot() {
    ArgumentCaptor<Map<String, JsonNode>> jsons = ArgumentCaptor.forClass(Map.class);
    verify(engine).startProcess(eq("vehicleRegistration"), anyMap(), jsons.capture(), any());
    return jsons.getValue().get("personSnapshot");
  }

  @Test
  void anUnlinkedPersonsCaseStartsForThePersonId() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);

    mvc.perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.processInstanceId").value("pi-new"))
        .andExpect(jsonPath("$.owner").value("person:" + BART_ID));

    assertThat(startedStrings())
        .containsEntry("onBehalfOf", "person:" + BART_ID)
        .containsEntry("assistedBy", "homer")
        .containsEntry("applicantCode", "39001010001");
  }

  @Test
  void aLinkedPersonsCaseStartsForTheirAccount() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);
    jdbc.update(
        "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
        "39001010001",
        "bart",
        Timestamp.from(Instant.now()));

    mvc.perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.owner").value("bart"));

    assertThat(startedStrings()).containsEntry("onBehalfOf", "bart");
  }

  @Test
  void contactDataAndOwnerInTheBodyAreIgnored() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);

    mvc.perform(
            start(
                    "{\"serviceKey\":\"vehicleRegistration\",\"personalCode\":\"39001010001\","
                        + "\"onBehalfOf\":\"mallory\",\"givenName\":\"Mallory\",\"contacts\":"
                        + "[{\"kind\":\"email\",\"value\":\"evil@example.com\",\"primary\":true}]}")
                .with(user("homer", "civil-servant")))
        .andExpect(status().isCreated());

    JsonNode snapshot = startedSnapshot();
    assertThat(snapshot.path("givenName").asString()).isEqualTo("Bart");
    assertThat(snapshot.path("contacts").toString())
        .contains("bart@example.com")
        .doesNotContain("evil@example.com");
    assertThat(startedStrings()).containsEntry("onBehalfOf", "person:" + BART_ID);
  }

  @Test
  void missingContactsAreRefusedAndNamed() throws Exception {
    PATCHBAY.answer(
        "person-find",
        200,
        "{\"id\":\""
            + BART_ID
            + "\",\"personalCode\":\"39001010001\",\"givenName\":\"Bart\","
            + "\"familyName\":\"Simpson\",\"contacts\":[{\"kind\":\"mobile\",\"value\":"
            + "\"+372 5555 0009\",\"relation\":\"relative\",\"name\":\"Marge\",\"primary\":false}]}");

    mvc.perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("missing_contacts"))
        .andExpect(jsonPath("$.missing[0]").value("email"))
        .andExpect(jsonPath("$.missing[1]").value("phone"));

    verify(engine, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anUnknownOrSuspendedServiceIsRefused() throws Exception {
    for (String key : List.of("nope", "oldService")) {
      mvc.perform(
              start("{\"serviceKey\":\"" + key + "\",\"personalCode\":\"39001010001\"}")
                  .with(user("homer", "civil-servant")))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("unknown_service"));
    }
    assertThat(PATCHBAY.calls).isEmpty();
    verify(engine, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anUnknownPersonIsNotFound() throws Exception {
    PATCHBAY.answer("person-find", 404, StubPatchbay.NOT_FOUND);

    mvc.perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("person_not_found"));
    verify(engine, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anApplicantIsForbiddenAndNothingStarts() throws Exception {
    mvc.perform(start(BART_START).with(user("bart", "applicant")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    assertThat(PATCHBAY.calls).isEmpty();
    verify(engine, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void withoutATokenTheStartAnswers401() throws Exception {
    mvc.perform(start(BART_START))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    verify(engine, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }
}
