package com.openregistry.backend.cases;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * The last completed form of a case through the real filter chains: resolved from the case history
 * record, so it works on a case the engine's history no longer holds. The engine mock answers no
 * history call at all.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LastFormControllerTest {

  private static final Instant T0 = Instant.parse("2026-10-01T08:00:00Z");
  private static final String DEFINITION = "vehicleRegistration:1:def";
  private static final byte[] REVIEW_FORM =
      "{\"id\":\"review\",\"type\":\"default\",\"components\":[]}".getBytes(StandardCharsets.UTF_8);

  @Autowired MockMvc mvc;
  @Autowired CaseHistoryIngest ingest;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private CaseFixtures fixtures;
  private String bart;
  private String pi;

  @BeforeEach
  void setUp() {
    fixtures = new CaseFixtures(ingest, json);
    bart = "bart-" + UUID.randomUUID();
    pi =
        fixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
            .complete("submit-1", bart, null)
            .openUser("review-1", "Task_Review", "review", "civil-servant", "homer")
            .complete("review-1", "homer", "approve")
            .openWait("pay-1", "Task_WaitForPayment")
            .complete("pay-1", null, null)
            .end("completed", "EndEvent_Approved")
            .apply();
    when(engine.deploymentIdOf(DEFINITION)).thenReturn("dep-1");
    when(engine.deploymentResource("dep-1", "review.form")).thenReturn(REVIEW_FORM);
  }

  private static JwtRequestPostProcessor user(String name) {
    return jwt().jwt(j -> j.claim("preferred_username", name));
  }

  private static RequestPostProcessor civilServant() {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.claim("preferred_username", "homer")
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of("civil-servant"))))
            .authorities(new RealmRoleAuthorities()));
  }

  @Test
  void starterGetsTheFormOfTheLastCompletedUserStepOfAnEndedCase() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", pi).with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("review"));

    verify(engine).deploymentIdOf(DEFINITION);
  }

  @Test
  void civilServantGetsTheFormOfAnyCase() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", pi).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("review"));
  }

  @Test
  void anotherApplicantGets404AndNoFormIsRead() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", pi).with(user("lisa")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"))
        .andExpect(jsonPath("$.message").value("No such case."));

    verify(engine, never()).deploymentResource(anyString(), anyString());
  }

  @Test
  void unknownCaseGets404LikeAForbiddenOne() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", "pi-unknown").with(civilServant()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"))
        .andExpect(jsonPath("$.message").value("No such case."));
  }

  @Test
  void caseWithoutACompletedUserStepGets404() throws Exception {
    String draft =
        fixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .openUser("submit-1", "Task_Submit", "owner-vehicle", null, bart)
            .apply();

    mvc.perform(get("/api/cases/{pi}/last-form", draft).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void aFormRefOutsideTheFormIdPatternIsNotFollowed() throws Exception {
    String odd =
        fixtures
            .start("pi-" + UUID.randomUUID(), "vehicleRegistration", bart, T0)
            .openUser("submit-1", "Task_Submit", "../../secret", null, bart)
            .complete("submit-1", bart, null)
            .apply();

    mvc.perform(get("/api/cases/{pi}/last-form", odd).with(user(bart)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    verify(engine, never()).deploymentResource(anyString(), anyString());
  }

  @Test
  void requestWithoutJwtIs401() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", pi))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));

    verify(engine, never()).deploymentIdOf(anyString());
  }
}
