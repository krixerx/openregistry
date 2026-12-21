package com.openregistry.backend.errors;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The refusals no controller words itself answer {@code {code, message}} too, through the real
 * filter chains: the codes the SPA translates (design D7 of support-spanish-language).
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApiErrorEnvelopeTest {

  @Autowired MockMvc mvc;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;
  @MockitoBean EngineClient engine;

  private static RequestPostProcessor user(String... roles) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.claim("preferred_username", "bart")
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(roles))))
            .authorities(new RealmRoleAuthorities()));
  }

  private static void refused(ResultActions result, HttpStatus status, String code)
      throws Exception {
    result
        .andExpect(status().is(status.value()))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.message").isNotEmpty());
  }

  @Test
  void unmatchedPathInsideAChainIsNotFound() throws Exception {
    refused(mvc.perform(get("/api/public/nothing-here")), HttpStatus.NOT_FOUND, "not_found");
    refused(
        mvc.perform(get("/api/cases/nothing/here/at-all").with(user())),
        HttpStatus.NOT_FOUND,
        "not_found");
  }

  @Test
  void theFormerRegistryPathsAreNotFound() throws Exception {
    refused(mvc.perform(get("/api/public/registry/vehicles")), HttpStatus.NOT_FOUND, "not_found");
    refused(
        mvc.perform(get("/api/public/registry/vehicles/WP0AB2A91KS123456")),
        HttpStatus.NOT_FOUND,
        "not_found");
  }

  @Test
  void unreadableBodyIsBadRequest() throws Exception {
    refused(
        mvc.perform(
            post("/api/public/consent/owner/some-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json")),
        HttpStatus.BAD_REQUEST,
        "bad_request");
  }

  @Test
  void missingOrMistypedParameterIsBadRequest() throws Exception {
    refused(
        mvc.perform(get("/api/statistics").with(user("statistics-viewer"))),
        HttpStatus.BAD_REQUEST,
        "bad_request");
    refused(
        mvc.perform(get("/api/cases/search").param("limit", "many").with(user())),
        HttpStatus.BAD_REQUEST,
        "bad_request");
  }

  @Test
  void wrongContentTypeIsUnsupportedMediaType() throws Exception {
    refused(
        mvc.perform(
            post("/api/public/payments/callback").contentType(MediaType.TEXT_PLAIN).content("x")),
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "unsupported_media_type");
  }

  @Test
  void wrongMethodIsMethodNotAllowed() throws Exception {
    refused(
        mvc.perform(delete("/api/public/services")),
        HttpStatus.METHOD_NOT_ALLOWED,
        "method_not_allowed");
  }

  @Test
  void noBearerIsUnauthorizedAndKeepsTheChallenge() throws Exception {
    refused(mvc.perform(get("/api/documents/mine")), HttpStatus.UNAUTHORIZED, "unauthorized");
    mvc.perform(get("/api/documents/mine"))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
  }

  @Test
  void malformedBearerIsUnauthorized() throws Exception {
    refused(
        mvc.perform(
            get("/api/documents/mine").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")),
        HttpStatus.UNAUTHORIZED,
        "unauthorized");
  }

  @Test
  void statisticsWithoutTheRoleIsForbidden() throws Exception {
    refused(
        mvc.perform(
            get("/api/statistics")
                .param("from", "2026-01-01")
                .param("to", "2026-01-31")
                .with(user("applicant"))),
        HttpStatus.FORBIDDEN,
        "forbidden");
  }

  @Test
  void pathOutsideTheClassesIsForbidden() throws Exception {
    refused(mvc.perform(get("/api/unclassified/anything")), HttpStatus.FORBIDDEN, "forbidden");
    refused(
        mvc.perform(get("/api/unclassified/anything").with(user())),
        HttpStatus.FORBIDDEN,
        "forbidden");
  }

  @Test
  void unexpectedFailureIsInternalErrorWithoutItsText() throws Exception {
    when(engine.latestProcessDefinitions()).thenThrow(new IllegalStateException("secret detail"));
    refused(
        mvc.perform(get("/api/public/services")),
        HttpStatus.INTERNAL_SERVER_ERROR,
        "internal_error");
    mvc.perform(get("/api/public/services"))
        .andExpect(jsonPath("$.message").value("Something went wrong on the server."));
  }
}
