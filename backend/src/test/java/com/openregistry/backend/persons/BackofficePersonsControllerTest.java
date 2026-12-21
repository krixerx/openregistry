package com.openregistry.backend.persons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The back-office person endpoints through the real filter chains, against an in-process Patchbay:
 * only civil servants, the code checked before the registry is asked, distinct refusal codes, and
 * the caller as the acting user.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BackofficePersonsControllerTest {

  private static final String BART_ID = "e698078e-6cd0-4ae0-804a-19138936165a";
  private static final String CONTACTS =
      "[{\"kind\":\"email\",\"value\":\"bart@example.com\",\"relation\":\"self\","
          + "\"primary\":true}]";

  private static final StubPatchbay PATCHBAY = start();

  @Autowired MockMvc mvc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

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
  void reset() {
    PATCHBAY.reset();
  }

  private static RequestPostProcessor user(String name, String... roles) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.subject("0b7c2a5e-sub-of-" + name)
                        .claim("preferred_username", name)
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(roles))))
            .authorities(new RealmRoleAuthorities()));
  }

  private static RequestPostProcessor homer() {
    return user("homer", "civil-servant");
  }

  private static MockHttpServletRequestBuilder json(
      MockHttpServletRequestBuilder request, String body) {
    return request.contentType(MediaType.APPLICATION_JSON).content(body);
  }

  @Test
  void aCivilServantFindsAPerson() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);

    mvc.perform(
            json(post("/api/backoffice/persons/search"), "{\"personalCode\":\" 39001010001 \"}")
                .with(homer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(BART_ID))
        .andExpect(jsonPath("$.contacts.length()").value(2));
    assertThat(PATCHBAY.calls.get(0).body()).isEqualTo("{\"personalCode\":\"39001010001\"}");
  }

  @Test
  void aSearchWithNoMatchAndADuplicateCreateGiveDistinctCodes() throws Exception {
    PATCHBAY.answer("person-find", 404, StubPatchbay.NOT_FOUND);
    PATCHBAY.answer("person-create", 409, StubPatchbay.EXISTS);

    mvc.perform(
            json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"39001010009\"}")
                .with(homer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("person_not_found"));
    mvc.perform(
            json(
                    post("/api/backoffice/persons"),
                    "{\"personalCode\":\"39001010001\",\"givenName\":\"Bart\","
                        + "\"familyName\":\"Simpson\",\"contacts\":"
                        + CONTACTS
                        + "}")
                .with(homer()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("person_exists"));
  }

  @Test
  void aMalformedCodeIsRefusedWithoutAskingTheRegistry() throws Exception {
    for (String code : List.of("3900101000", "390010100011", "3900101000!", "")) {
      mvc.perform(
              json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"" + code + "\"}")
                  .with(homer()))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("invalid_personal_code"));
      mvc.perform(
              json(
                      post("/api/backoffice/persons"),
                      "{\"personalCode\":\"" + code + "\",\"contacts\":" + CONTACTS + "}")
                  .with(homer()))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("invalid_personal_code"));
    }
    assertThat(PATCHBAY.calls).isEmpty();
  }

  @Test
  void theActingUserIsTheCallersUsernameWhateverTheBodySays() throws Exception {
    PATCHBAY.answer("person-update", 200, StubPatchbay.BART);

    mvc.perform(
            json(
                    put("/api/backoffice/persons/" + BART_ID),
                    "{\"givenName\":\"Bart\",\"familyName\":\"Simpson\",\"actingUser\":\"mallory\","
                        + "\"contacts\":"
                        + CONTACTS
                        + "}")
                .with(homer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(BART_ID));

    assertThat(PATCHBAY.calls).hasSize(1);
    assertThat(PATCHBAY.calls.get(0).body())
        .contains("\"id\":\"" + BART_ID + "\"")
        .contains("\"actingUser\":\"homer\"")
        .doesNotContain("mallory");
  }

  @Test
  void anUpdateWithoutContactsIsRefusedSoItCannotWipeThem() throws Exception {
    mvc.perform(
            json(
                    put("/api/backoffice/persons/" + BART_ID),
                    "{\"givenName\":\"Bart\",\"familyName\":\"Simpson\"}")
                .with(homer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_contacts"));
    assertThat(PATCHBAY.calls).isEmpty();
  }

  @Test
  void anUpdateOfAnIdThatIsNoUuidIsNotFound() throws Exception {
    mvc.perform(json(put("/api/backoffice/persons/not-a-uuid"), "{\"contacts\":[]}").with(homer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("person_not_found"));
    assertThat(PATCHBAY.calls).isEmpty();
  }

  @Test
  void patchbayFailingIsAnUnavailableRegistryWithoutDetail() throws Exception {
    PATCHBAY.answer(
        "person-find", 500, "{\"message\":\"boom\",\"detail\":\"stack trace with 39001010001\"}");

    mvc.perform(
            json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"39001010001\"}")
                .with(homer()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("person_registry_unavailable"))
        .andExpect(content().string(Matchers.not(Matchers.containsString("39001010001"))));
  }

  @Test
  void anApplicantIsForbiddenOnEveryPersonEndpoint() throws Exception {
    PATCHBAY.answer("person-find", 200, StubPatchbay.BART);
    RequestPostProcessor bart = user("bart", "applicant");

    mvc.perform(
            json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"39001010001\"}")
                .with(bart))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    mvc.perform(
            json(post("/api/backoffice/persons"), "{\"personalCode\":\"39001010001\"}").with(bart))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    mvc.perform(json(put("/api/backoffice/persons/" + BART_ID), "{\"contacts\":[]}").with(bart))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    assertThat(PATCHBAY.calls).isEmpty();
  }

  @Test
  void anAdminWithoutTheCivilServantRoleIsForbidden() throws Exception {
    mvc.perform(
            json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"39001010001\"}")
                .with(user("admin", "openregistry-admin")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
    assertThat(PATCHBAY.calls).isEmpty();
  }

  @Test
  void withoutATokenThePersonEndpointsAnswer401() throws Exception {
    mvc.perform(json(post("/api/backoffice/persons/search"), "{\"personalCode\":\"39001010001\"}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(json(put("/api/backoffice/persons/" + BART_ID), "{\"contacts\":[]}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(
            json(
                post("/api/backoffice/persons"),
                "{\"personalCode\":\"39001010001\",\"contacts\":[]}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    assertThat(PATCHBAY.calls).isEmpty();
  }
}
