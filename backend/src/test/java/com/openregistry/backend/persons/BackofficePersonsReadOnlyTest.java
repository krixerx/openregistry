package com.openregistry.backend.persons;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * A deployment whose person registry accepts no writes: create and edit answer 501 {@code
 * not_supported}. Patchbay points at a port nothing listens on, so a call would fail with 503.
 */
@SpringBootTest(
    properties = {
      "app.persons.writes=false",
      "app.patchbay.url=http://127.0.0.1:9",
      "app.patchbay.api-key=test-patchbay-key"
    })
@AutoConfigureMockMvc
class BackofficePersonsReadOnlyTest {

  @Autowired MockMvc mvc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private static final RequestPostProcessor HOMER =
      Backoffice.through(
          jwt()
              .jwt(
                  j ->
                      j.claim("preferred_username", "homer")
                          .claim("azp", Backoffice.CLIENT)
                          .claim("realm_access", Map.of("roles", List.of("civil-servant"))))
              .authorities(new RealmRoleAuthorities()));

  @Test
  void createAndEditAreRefusedAsNotSupported() throws Exception {
    mvc.perform(
            post("/api/backoffice/persons")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"personalCode\":\"39001010001\",\"contacts\":[]}")
                .with(HOMER))
        .andExpect(status().isNotImplemented())
        .andExpect(jsonPath("$.code").value("not_supported"));
    mvc.perform(
            put("/api/backoffice/persons/e698078e-6cd0-4ae0-804a-19138936165a")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"givenName\":\"Bart\",\"familyName\":\"Simpson\",\"contacts\":[]}")
                .with(HOMER))
        .andExpect(status().isNotImplemented())
        .andExpect(jsonPath("$.code").value("not_supported"));
  }
}
