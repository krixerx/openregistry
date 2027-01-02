package com.openregistry.backend.security;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Each class of paths takes only its own credential (docs/security.md rule 5). */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.internal-task-token=" + ApiEndpointClassesTest.TOKEN)
class ApiEndpointClassesTest {

  static final String TOKEN = "test-internal-token";

  private static final String BATCH =
      "{\"processInstanceId\":\"pi-endpoint-classes\",\"events\":[{\"eventId\":\"e1\","
          + "\"seq\":1,\"occurredAt\":\"2026-12-05T10:00:00Z\",\"type\":\"case-started\","
          + "\"serviceKey\":\"s\",\"processDefinitionId\":\"s:1:d\",\"startedBy\":\"bart\"}]}";

  @Autowired MockMvc mockMvc;
  @MockitoBean EngineClient engineClient;

  @Test
  void internalEndpointWithoutTokenIs401() throws Exception {
    mockMvc
        .perform(
            post("/api/internal/case-history/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("invalid_internal_token"));
  }

  @Test
  void feeQuoteWithoutTokenIs401() throws Exception {
    mockMvc.perform(get("/api/internal/payments/quote/pi-1")).andExpect(status().isUnauthorized());
  }

  @Test
  void feeQuoteWithTokenIsThePacksFee() throws Exception {
    when(engineClient.findActiveById("pi-1"))
        .thenReturn(new EngineClient.ProcessInstanceRef("pi-1", "businessRegistration"));
    mockMvc
        .perform(get("/api/internal/payments/quote/pi-1").header("X-Internal-Token", TOKEN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.amount").value(265.00))
        .andExpect(jsonPath("$.currency").value("EUR"));
    mockMvc
        .perform(get("/api/internal/payments/quote/pi-unknown").header("X-Internal-Token", TOKEN))
        .andExpect(status().isNotFound());
  }

  @Test
  void formGatewayNeedsAUserJwtAndNotTheInternalToken() throws Exception {
    mockMvc
        .perform(get("/api/forms/tasks/t-1").header("X-Internal-Token", TOKEN))
        .andExpect(status().isUnauthorized());
    mockMvc
        .perform(
            post("/api/forms/tasks/t-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .header("X-Internal-Token", TOKEN))
        .andExpect(status().isUnauthorized());
    mockMvc.perform(get("/api/public/forms/tasks/t-1")).andExpect(status().isNotFound());
  }

  @Test
  void notificationsNeedAUserJwtAndNotTheInternalToken() throws Exception {
    for (String path : List.of("", "/stream", "/anything")) {
      mockMvc
          .perform(get("/api/notifications" + path))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("unauthorized"));
      mockMvc
          .perform(get("/api/notifications" + path).header("X-Internal-Token", TOKEN))
          .andExpect(status().isUnauthorized());
    }
    mockMvc
        .perform(
            get("/api/notifications").with(jwt().jwt(j -> j.claim("preferred_username", "bart"))))
        .andExpect(status().isOk());
  }

  @Test
  void internalEndpointWithWrongTokenIs401() throws Exception {
    mockMvc
        .perform(
            post("/api/internal/case-history/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH)
                .header("X-Internal-Token", "not-" + TOKEN))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void internalEndpointIgnoresAUserJwt() throws Exception {
    // A user's Bearer does not open the engine's paths.
    mockMvc
        .perform(
            post("/api/internal/case-history/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH)
                .with(jwt().jwt(j -> j.claim("preferred_username", "bart"))))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void internalEndpointWithTheTokenIsServed() throws Exception {
    mockMvc
        .perform(
            post("/api/internal/case-history/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BATCH)
                .header("X-Internal-Token", TOKEN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(1));
  }

  @Test
  void anUnknownDocumentPathNeedsABearer() throws Exception {
    // Outside /api/internal/, so it needs a Bearer.
    mockMvc
        .perform(
            post("/api/documents/server-upload")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void unmatchedApiPathIsDenied() throws Exception {
    mockMvc.perform(get("/api/unclassified/anything")).andExpect(status().isForbidden());
    mockMvc.perform(get("/api/internalx/cases")).andExpect(status().isForbidden());
    mockMvc.perform(get("/error")).andExpect(status().isForbidden());
  }

  @Test
  void unmatchedPathIsDeniedEvenWithAUserJwt() throws Exception {
    mockMvc
        .perform(get("/api/unclassified/anything").with(jwt()))
        .andExpect(status().isForbidden());
  }

  @Test
  void reviewerGets404ForANonExistentCase() throws Exception {
    when(engineClient.runningInstanceExists("pi-missing")).thenReturn(false);

    mockMvc
        .perform(
            get("/api/documents/{pi}", "pi-missing")
                .with(
                    jwt()
                        .jwt(
                            j ->
                                j.claim("preferred_username", "homer")
                                    .claim(
                                        "realm_access",
                                        Map.of("roles", List.of("civil-servant"))))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void publicReferenceDataStaysPublic() throws Exception {
    mockMvc.perform(get("/api/public/services")).andExpect(status().isOk());
  }

  @Test
  void theBackendServesNoRegistry() throws Exception {
    mockMvc.perform(get("/api/public/registry/vehicles")).andExpect(status().isNotFound());
    mockMvc
        .perform(
            get("/api/internal/registry/vehicles/WP0AB2A91KS123456")
                .header("X-Internal-Token", TOKEN))
        .andExpect(status().isNotFound());
    mockMvc
        .perform(
            put("/api/internal/registry/test-books/BOOK-A")
                .header("X-Internal-Token", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"x\"}"))
        .andExpect(status().isNotFound());
  }
}
