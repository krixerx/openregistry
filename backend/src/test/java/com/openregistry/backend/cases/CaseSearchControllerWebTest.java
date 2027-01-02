package com.openregistry.backend.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

/**
 * Ranking, filters and the newest cases without keywords, each only over the cases the caller may
 * see.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CaseSearchControllerWebTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryReader caseHistoryReader;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean EngineClient engineClient;

  private CaseFixtures caseFixtures;
  private String bart;
  private String lisa;
  private String service;

  @BeforeEach
  void setUp() {
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    String run = UUID.randomUUID().toString();
    bart = "bart-" + run;
    lisa = "lisa-" + run;
    service = "svc-" + run.replace("-", "");
  }

  private String caseOf(String starter, Instant at, String dataName, String dataJson) {
    return caseFixtures
        .start("pi-" + UUID.randomUUID(), service, starter, at)
        .data(dataName, dataJson)
        .apply();
  }

  private static RequestPostProcessor user(String name) {
    return jwt().jwt(j -> j.claim("preferred_username", name));
  }

  @Test
  void anApplicantFindsOnlyTheirOwnCases() throws Exception {
    String mine = caseOf(bart, T0, "note", "\"missing insurance clearance\"");
    caseOf(lisa, T0.plusSeconds(60), "note", "\"also stuck on insurance\"");

    mockMvc
        .perform(get("/api/cases/search").param("q", "stuck because of insurance").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(1))
        .andExpect(jsonPath("$.results[0].processInstanceId").value(mine))
        .andExpect(jsonPath("$.results[0].service").value(service))
        .andExpect(jsonPath("$.results[0].status").value("running"))
        .andExpect(
            jsonPath("$.results[0].summary")
                .value(org.hamcrest.Matchers.containsString("insurance")));
  }

  @Test
  void aCaseIsFoundByItsApplicantsName() {
    String named =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), service, bart, T0)
            .named("Bart Simpson")
            .apply();
    caseOf(bart, T0, "note", "\"insurance\"");

    List<CaseHistory> found = caseHistoryReader.search(bart, service, null, Set.of("simpson"), 200);

    assertThat(found).extracting(CaseHistory::getProcessInstanceId).containsExactly(named);
  }

  @Test
  void theCallersScopeIsInTheQuery() {
    caseOf(bart, T0, "note", "\"insurance\"");
    caseOf(lisa, T0, "note", "\"insurance\"");

    List<CaseHistory> found =
        caseHistoryReader.search(bart, service, null, Set.of("insurance"), 200);

    assertThat(found).extracting(CaseHistory::getStartedBy).containsExactly(bart);
  }

  @Test
  void keywordOverlapOutranksRecency() throws Exception {
    String strong = caseOf(bart, T0, "note", "\"permit rejected over insurance\"");
    String weak = caseOf(bart, T0.plusSeconds(60), "note", "\"permit awaiting review\"");

    mockMvc
        .perform(
            get("/api/cases/search").param("q", "permit rejected over insurance").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(2))
        .andExpect(jsonPath("$.results[0].processInstanceId").value(strong))
        .andExpect(jsonPath("$.results[1].processInstanceId").value(weak));
  }

  @Test
  void nonMatchingCasesAreDroppedWhenAQueryIsGiven() throws Exception {
    caseOf(bart, T0, "vin", "\"WVW123\"");

    mockMvc
        .perform(get("/api/cases/search").param("q", "medical assessment").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(0));
  }

  @Test
  void statusAndServiceFiltersApply() throws Exception {
    String ended =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), service, bart, T0)
            .end("completed", "EndEvent_Approved")
            .apply();
    caseOf(bart, T0.plusSeconds(60), "note", "\"running\"");

    mockMvc
        .perform(
            get("/api/cases/search")
                .param("service", service)
                .param("status", "completed")
                .with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(1))
        .andExpect(jsonPath("$.results[0].processInstanceId").value(ended));
  }

  @Test
  void aReviewerAtTheCitizenPortalSearchesOnlyTheirOwnCases() throws Exception {
    caseOf(bart, T0, "note", "\"insurance\"");

    mockMvc
        .perform(
            get("/api/cases/search")
                .param("service", service)
                .with(
                    jwt()
                        .jwt(
                            j ->
                                j.claim("preferred_username", "homer")
                                    .claim("azp", "openregistry-frontend")
                                    .claim(
                                        "realm_access",
                                        Map.of("roles", List.of("civil-servant", "applicant"))))
                        .authorities(new RealmRoleAuthorities())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(0));
  }

  @Test
  void aReviewerSearchesEveryCase() throws Exception {
    caseOf(bart, T0, "note", "\"insurance\"");
    caseOf(lisa, T0, "note", "\"insurance\"");

    mockMvc
        .perform(
            get("/api/cases/search")
                .param("service", service)
                .with(
                    Backoffice.through(
                        jwt()
                            .jwt(
                                j ->
                                    j.claim("preferred_username", "homer")
                                        .claim("azp", Backoffice.CLIENT)
                                        .claim(
                                            "realm_access",
                                            Map.of("roles", List.of("civil-servant"))))
                            .authorities(new RealmRoleAuthorities()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(2));
  }

  @Test
  void noParametersReturnsTheNewestCases() throws Exception {
    caseOf(bart, T0, "a", "1");
    String newest = caseOf(bart, T0.plusSeconds(60), "a", "2");

    mockMvc
        .perform(get("/api/cases/search").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(2))
        .andExpect(jsonPath("$.results[0].processInstanceId").value(newest));
  }

  @Test
  void anUnknownStatusIs400() throws Exception {
    mockMvc
        .perform(get("/api/cases/search").param("status", "sent-back").with(user(bart)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("status must be running, completed or cancelled."));
  }

  @Test
  void searchWithoutJwtIs401() throws Exception {
    mockMvc
        .perform(get("/api/cases/search"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
  }
}
