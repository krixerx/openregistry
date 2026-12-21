package com.openregistry.backend.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Back-office roles count only through the back office: a token issued to the back-office client
 * and the internal ingress's token. Without both, every request of such a caller is refused.
 */
@SpringBootTest(properties = "app.backoffice.ingress-token=test-ingress-token")
@AutoConfigureMockMvc
class BackofficeAccessTest {

  private static final String INGRESS = "test-ingress-token";

  @Autowired MockMvc mvc;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;
  @MockitoBean EngineClient engine;

  private static RequestPostProcessor token(String client, String role) {
    return jwt()
        .jwt(
            j -> {
              j.claim("preferred_username", "someone")
                  .claim("realm_access", Map.of("roles", List.of(role)));
              if (client != null) {
                j.claim("azp", client);
              }
            })
        .authorities(new RealmRoleAuthorities());
  }

  private ResultActions send(MockHttpServletRequestBuilder request, String ingress)
      throws Exception {
    if (ingress != null) {
      request.header(BackofficeAccessFilter.INGRESS_HEADER, ingress);
    }
    return mvc.perform(request);
  }

  private static void refused(ResultActions result) throws Exception {
    result
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("backoffice_only"))
        .andExpect(jsonPath("$.message").value("This account works only in the back office."));
  }

  @ParameterizedTest
  @ValueSource(strings = {"civil-servant", "openregistry-admin", "statistics-viewer"})
  void aBackofficeRoleWithACitizenPortalTokenIsRefusedEverywhere(String role) throws Exception {
    refused(send(get("/api/cases").with(token("openregistry-frontend", role)), INGRESS));
    refused(send(get("/api/review/cases").with(token("openregistry-mcp", role)), INGRESS));
    refused(send(get("/api/cases").with(token(null, role)), null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"civil-servant", "openregistry-admin", "statistics-viewer"})
  void aBackofficeTokenOutsideTheInternalIngressIsRefused(String role) throws Exception {
    refused(send(get("/api/cases").with(token(Backoffice.CLIENT, role)), null));
    refused(send(get("/api/cases").with(token(Backoffice.CLIENT, role)), "wrong-token"));
    refused(send(get("/api/cases").with(token(Backoffice.CLIENT, role)), ""));
  }

  @Test
  void aCivilServantThroughTheBackofficeIsServed() throws Exception {
    send(get("/api/cases").with(token(Backoffice.CLIENT, "civil-servant")), INGRESS)
        .andExpect(status().isOk());
  }

  @Test
  void anApplicantIsServedWithoutTheBackoffice() throws Exception {
    send(get("/api/cases").with(token("openregistry-frontend", "applicant")), null)
        .andExpect(status().isOk());
  }
}
