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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Only civil servants start a case for someone. The person comes from the registry and must have
 * contacts, and a linked account becomes the owner.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BackofficeCasesControllerTest {

  private static final String BART_ID = "e698078e-6cd0-4ae0-804a-19138936165a";
  private static final StubPatchbay PATCHBAY = start();

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbcTemplate;
  @MockitoBean EngineClient engineClient;

  private final ObjectMapper objectMapper = new ObjectMapper();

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
    jdbcTemplate.update("delete from account_link where personal_code = '39001010001'");
    when(engineClient.latestProcessDefinitions())
        .thenReturn(
            List.of(
                objectMapper.readTree(
                    "{\"id\":\"vehicleRegistration:1:a\",\"key\":\"vehicleRegistration\","
                        + "\"name\":\"Vehicle\",\"version\":1,\"suspended\":false}"),
                objectMapper.readTree(
                    "{\"id\":\"old:1:b\",\"key\":\"oldService\",\"version\":1,"
                        + "\"suspended\":true}")));
    when(engineClient.startProcess(anyString(), anyMap(), anyMap(), any())).thenReturn("pi-new");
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
    verify(engineClient)
        .startProcess(eq("vehicleRegistration"), strings.capture(), anyMap(), any());
    return strings.getValue();
  }

  @SuppressWarnings("unchecked")
  private JsonNode startedSnapshot() {
    ArgumentCaptor<Map<String, JsonNode>> jsons = ArgumentCaptor.forClass(Map.class);
    verify(engineClient).startProcess(eq("vehicleRegistration"), anyMap(), jsons.capture(), any());
    return jsons.getValue().get("personSnapshot");
  }

  @Test
  void anUnlinkedPersonsCaseStartsForThePersonId() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);

    mockMvc
        .perform(start(BART_START).with(user("homer", "civil-servant")))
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
    jdbcTemplate.update(
        "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
        "39001010001",
        "bart",
        Timestamp.from(Instant.now()));

    mockMvc
        .perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.owner").value("bart"));

    assertThat(startedStrings()).containsEntry("onBehalfOf", "bart");
  }

  @Test
  void contactDataAndOwnerInTheBodyAreIgnored() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);

    mockMvc
        .perform(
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

    mockMvc
        .perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("missing_contacts"))
        .andExpect(jsonPath("$.missing[0]").value("email"))
        .andExpect(jsonPath("$.missing[1]").value("phone"));

    verify(engineClient, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anUnknownOrSuspendedServiceIsRefused() throws Exception {
    for (String key : List.of("nope", "oldService")) {
      mockMvc
          .perform(
              start("{\"serviceKey\":\"" + key + "\",\"personalCode\":\"39001010001\"}")
                  .with(user("homer", "civil-servant")))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("unknown_service"));
    }
    assertThat(PATCHBAY.calls).isEmpty();
    verify(engineClient, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anUnknownPersonIsNotFound() throws Exception {
    PATCHBAY.answer("person-find", 404, StubPatchbay.NOT_FOUND);

    mockMvc
        .perform(start(BART_START).with(user("homer", "civil-servant")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("person_not_found"));
    verify(engineClient, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void anApplicantIsForbiddenAndNothingStarts() throws Exception {
    mockMvc
        .perform(start(BART_START).with(user("bart", "applicant")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    assertThat(PATCHBAY.calls).isEmpty();
    verify(engineClient, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }

  @Test
  void withoutATokenTheStartAnswers401() throws Exception {
    mockMvc
        .perform(start(BART_START))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    verify(engineClient, never()).startProcess(anyString(), anyMap(), anyMap(), any());
  }
}
