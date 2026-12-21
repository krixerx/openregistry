package com.openregistry.backend.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.statistics.StatisticsService;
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
 * and the internal ingress's token. Anywhere else the caller keeps only their other roles.
 */
@SpringBootTest(properties = "app.backoffice.ingress-token=test-ingress-token")
@AutoConfigureMockMvc
class BackofficeAccessTest {

  private static final String INGRESS = "test-ingress-token";

  @Autowired MockMvc mvc;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;
  @MockitoBean EngineClient engine;
  @MockitoBean StatisticsService statistics;

  private static RequestPostProcessor token(String client, String... roles) {
    return jwt()
        .jwt(
            j -> {
              j.claim("preferred_username", "someone")
                  .claim("realm_access", Map.of("roles", List.of(roles)));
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

  private static MockHttpServletRequestBuilder statisticsRequest() {
    return get("/api/statistics").param("from", "2026-10-01").param("to", "2026-10-02");
  }

  private static void forbidden(ResultActions result) throws Exception {
    result.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"openregistry-frontend", "openregistry-mcp"})
  void aStaffRoleWithAnotherClientsTokenCountsForNothingEvenWithTheIngressToken(String client)
      throws Exception {
    forbidden(send(statisticsRequest().with(token(client, "statistics-viewer")), INGRESS));
    forbidden(send(get("/api/review/cases").with(token(client, "civil-servant")), INGRESS));
    forbidden(
        send(get("/api/admin/assignment").with(token(client, "openregistry-admin")), INGRESS));
    forbidden(send(statisticsRequest().with(token(null, "statistics-viewer")), null));
    verify(statistics, never()).report(any());
  }

  @Test
  void aBackofficeTokenOutsideTheInternalIngressCountsForNothing() throws Exception {
    for (String ingress : new String[] {null, "wrong-token", ""}) {
      forbidden(
          send(statisticsRequest().with(token(Backoffice.CLIENT, "statistics-viewer")), ingress));
    }
    verify(statistics, never()).report(any());
  }

  @Test
  void aStaffMemberAtTheCitizenPortalIsServedAsTheApplicantTheyAlsoAre() throws Exception {
    send(get("/api/cases").with(token("openregistry-frontend", "civil-servant", "applicant")), null)
        .andExpect(status().isOk());
  }

  @Test
  void aStatisticsViewerThroughTheBackofficeIsServed() throws Exception {
    send(statisticsRequest().with(token(Backoffice.CLIENT, "statistics-viewer")), INGRESS)
        .andExpect(status().isOk());
  }
}
