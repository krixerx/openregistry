package com.openregistry.backend.casehistory;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The case history API through the real filter chains. Every test has its own users and service,
 * because the tests share one database.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CaseHistoryControllerTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00Z");

  @Autowired MockMvc mockMvc;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired CaseHistoryStepRepository caseHistoryStepRepository;
  @Autowired TransactionTemplate transactionTemplate;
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
    service = "svc-" + run;
  }

  private static String id() {
    return "pi-" + UUID.randomUUID();
  }

  private static RequestPostProcessor user(String name, String... roles) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.claim("preferred_username", name)
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(roles))))
            .authorities(new RealmRoleAuthorities()));
  }

  private RequestPostProcessor civilServant() {
    return user("homer", "civil-servant");
  }

  private String sentBackCase(String starter, Instant at) {
    return caseFixtures
        .start(id(), service, starter, at)
        .data("caseNumber", "\"VR-1\"")
        .named("Bart Simpson")
        .data("owner", "{\"address\":{\"city\":\"Springfield\"}}")
        .openUser("submit-1", "Task_Submit", "owner-vehicle", null, starter)
        .complete("submit-1", starter, null)
        .openUser("review-1", "Task_Review", "review", "civil-servant", null)
        .assign("review-1", "homer")
        .data("sendBackReason", "\"Insurance missing\"")
        .data("decision", "\"sendback\"")
        .complete("review-1", "homer", "sendback")
        .openUser("submit-2", "Task_Submit", "owner-vehicle", null, starter)
        .apply();
  }

  private String endedCase(String starter, Instant at) {
    return caseFixtures
        .start(id(), service, starter, at)
        .named("Lisa")
        .openUser("submit-1", "Task_Submit", "owner-vehicle", null, starter)
        .complete("submit-1", starter, null)
        .end("completed", "EndEvent_Approved")
        .apply();
  }

  @Test
  void applicantListsOnlyTheirOwnCasesNewestFirst() throws Exception {
    String older = endedCase(bart, T0);
    String newer = sentBackCase(bart, T0.plusSeconds(3600));
    endedCase(lisa, T0.plusSeconds(7200));

    mockMvc
        .perform(get("/api/cases").param("size", "500").with(user(bart, "applicant")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(200))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(newer))
        .andExpect(jsonPath("$.items[0].status").value("running"))
        .andExpect(jsonPath("$.items[0].caseNumber").value("VR-1"))
        .andExpect(jsonPath("$.items[0].openStep.taskKey").value("Task_Submit"))
        .andExpect(jsonPath("$.items[0].openStep.position").value(2))
        .andExpect(jsonPath("$.items[0].sendBackReason").value("Insurance missing"))
        .andExpect(jsonPath("$.items[0].applicantName").value("Bart Simpson"))
        .andExpect(jsonPath("$.items[1].processInstanceId").value(older))
        .andExpect(jsonPath("$.items[1].status").value("completed"))
        .andExpect(jsonPath("$.items[1].outcome").value("EndEvent_Approved"))
        .andExpect(jsonPath("$.items[1].openStep").doesNotExist())
        .andExpect(jsonPath("$.items[1].sendBackReason").doesNotExist());

    mockMvc
        .perform(get("/api/cases/count").with(user(bart, "applicant")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(2));
  }

  @Test
  void pagesSplitTheListAndKeepTheTotal() throws Exception {
    endedCase(bart, T0);
    String newest = endedCase(bart, T0.plusSeconds(60));

    mockMvc
        .perform(get("/api/cases").param("page", "1").param("size", "1").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(
            jsonPath("$.items[0].processInstanceId").value(org.hamcrest.Matchers.not(newest)));
  }

  @Test
  void aCivilServantsOwnListHoldsOnlyTheCasesTheyStarted() throws Exception {
    endedCase(bart, T0);
    String reviewer = "homer-" + UUID.randomUUID();

    mockMvc
        .perform(get("/api/cases").with(user(reviewer, "civil-servant")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(0))
        .andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void starterReadsTheHistoryOfTheirEndedCase() throws Exception {
    String pi = sentBackCase(bart, T0);

    mockMvc
        .perform(get("/api/cases/{id}/history", pi).with(user(bart, "applicant")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processInstanceId").value(pi))
        .andExpect(jsonPath("$.serviceKey").value(service))
        .andExpect(jsonPath("$.processDefinitionId").value(service + ":1:def"))
        .andExpect(jsonPath("$.startedBy").value(bart))
        .andExpect(jsonPath("$.startedAt").value("2026-11-01T08:00:00Z"))
        .andExpect(jsonPath("$.data.owner.address.city").value("Springfield"))
        .andExpect(jsonPath("$.data.decision").value("sendback"))
        .andExpect(jsonPath("$.steps.length()").value(3))
        .andExpect(jsonPath("$.steps[1].taskKey").value("Task_Review"))
        .andExpect(jsonPath("$.steps[1].status").value("completed"))
        .andExpect(jsonPath("$.steps[1].assignee").value("homer"))
        .andExpect(jsonPath("$.steps[1].outcome").value("sendback"))
        .andExpect(jsonPath("$.steps[1].candidateGroup").value("civil-servant"))
        .andExpect(jsonPath("$.steps[2].status").value("open"))
        .andExpect(jsonPath("$.openStep.position").value(2));
  }

  @Test
  void anotherApplicantGetsTheSame404AsAnUnknownId() throws Exception {
    String pi = endedCase(bart, T0);

    mockMvc
        .perform(get("/api/cases/{id}/history", pi).with(user(lisa, "applicant")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"))
        .andExpect(jsonPath("$.message").value("No such case."));
    mockMvc
        .perform(get("/api/cases/{id}/history", id()).with(user(lisa, "applicant")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"))
        .andExpect(jsonPath("$.message").value("No such case."));
  }

  @Test
  void civilServantReadsAnyCaseButNotAnUnknownOne() throws Exception {
    String pi = endedCase(bart, T0);

    mockMvc
        .perform(get("/api/cases/{id}/history", pi).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.startedBy").value(bart));
    mockMvc
        .perform(get("/api/cases/{id}/history", id()).with(civilServant()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("No such case."));
  }

  @Test
  void aDeletedDraftIsGoneForItsStarterAndReviewers() throws Exception {
    String pi = caseFixtures.start(id(), service, bart, T0).apply();
    transactionTemplate.executeWithoutResult(
        s -> caseHistoryRepository.findById(pi).orElseThrow().markDeleted(T0));

    mockMvc
        .perform(get("/api/cases/{id}/history", pi).with(user(bart, "applicant")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc
        .perform(get("/api/cases/{id}/history", pi).with(civilServant()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
    mockMvc
        .perform(get("/api/cases/count").with(user(bart)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.count").value(0));
  }

  @Test
  void reviewersListEveryApplicantsCasesIncludingEndedOnes() throws Exception {
    String running = sentBackCase(bart, T0.plusSeconds(60));
    String ended = endedCase(lisa, T0);

    mockMvc
        .perform(get("/api/review/cases").param("service", service).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(running))
        .andExpect(jsonPath("$.items[0].applicantName").value("Bart Simpson"))
        .andExpect(jsonPath("$.items[0].openStep.taskKey").value("Task_Submit"))
        .andExpect(jsonPath("$.items[0].sendBackReason").value("Insurance missing"))
        .andExpect(jsonPath("$.items[1].processInstanceId").value(ended))
        .andExpect(jsonPath("$.items[1].applicantName").value("Lisa"))
        .andExpect(jsonPath("$.items[1].status").value("completed"));

    mockMvc
        .perform(
            get("/api/review/cases")
                .param("service", service)
                .param("status", "completed")
                .with(user("root", "openregistry-admin")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].processInstanceId").value(ended));
  }

  @Test
  void anAssistedCaseInCorrectionsCarriesItsOperatorAndThePersonsContacts() throws Exception {
    String person = "person:" + UUID.randomUUID();
    String assisted =
        caseFixtures
            .start(id(), service, "service-account", T0.plusSeconds(60))
            .data("onBehalfOf", "\"" + person + "\"")
            .data("assistedBy", "\"homer\"")
            .data(
                "personSnapshot",
                "{\"givenName\":\"Maggie\",\"contacts\":[{\"kind\":\"mobile\","
                    + "\"value\":\"+372 5555 0002\",\"relation\":\"self\",\"primary\":true},"
                    + "{\"kind\":\"phone\",\"value\":\"+372 5555 0003\","
                    + "\"relation\":\"relative\",\"name\":\"Marge\",\"primary\":false}]}")
            .openUser("submit-1", "Task_Submit", "owner-vehicle", null, person)
            .completeAs("submit-1", person, "homer", null)
            .data("sendBackReason", "\"Insurance missing\"")
            .openUser("submit-2", "Task_Submit", "owner-vehicle", null, person)
            .apply();
    String selfStarted = endedCase(lisa, T0);

    mockMvc
        .perform(get("/api/review/cases").param("service", service).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].processInstanceId").value(assisted))
        .andExpect(jsonPath("$.items[0].sendBackReason").value("Insurance missing"))
        .andExpect(jsonPath("$.items[0].assistedBy").value("homer"))
        .andExpect(jsonPath("$.items[0].ownerContacts.length()").value(2))
        .andExpect(jsonPath("$.items[0].ownerContacts[1].name").value("Marge"))
        .andExpect(jsonPath("$.items[1].processInstanceId").value(selfStarted))
        .andExpect(jsonPath("$.items[1].assistedBy").doesNotExist())
        .andExpect(jsonPath("$.items[1].ownerContacts").doesNotExist());

    mockMvc
        .perform(get("/api/cases/" + assisted + "/history").with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assistedBy").value("homer"))
        .andExpect(jsonPath("$.steps[0].assignee").value(person))
        .andExpect(jsonPath("$.steps[0].completedBy").value("homer"))
        .andExpect(jsonPath("$.ownerContacts[0].value").value("+372 5555 0002"));
  }

  @Test
  void anApplicantMayNotListEveryCase() throws Exception {
    sentBackCase(bart, T0);
    mockMvc
        .perform(get("/api/review/cases").param("service", service).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(1));

    mockMvc
        .perform(get("/api/review/cases").param("service", service).with(user(bart, "applicant")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("forbidden"));
  }

  @Test
  void anUnknownStatusFilterIs400() throws Exception {
    mockMvc
        .perform(get("/api/review/cases").param("status", "deleted").with(civilServant()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("bad_request"));
  }

  @Test
  void everyReadNeedsAToken() throws Exception {
    String pi = endedCase(bart, T0);
    for (String path :
        List.of(
            "/api/cases",
            "/api/cases/count",
            "/api/cases/" + pi + "/history",
            "/api/review/cases")) {
      mockMvc
          .perform(get(path))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("unauthorized"));
    }
  }

  private static RequestPostProcessor user(String name) {
    return user(name, "applicant");
  }
}
