package com.openregistry.backend.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.security.Backoffice;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

/** Only administrators reach the assignment settings. */
@SpringBootTest(properties = "app.assignment.reviewer-group=civil-servant")
@AutoConfigureMockMvc
class AssignmentAdminControllerTest {

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired ObjectMapper objectMapper;
  @Autowired AssignmentStore assignmentStore;
  @MockitoBean EngineClient engineClient;

  @BeforeEach
  void setUp() {
    jdbcTemplate.update("delete from assignment_record");
    jdbcTemplate.update("delete from assignment_reviewer");
    jdbcTemplate.update("delete from assignment_service");
    when(engineClient.latestProcessDefinitions())
        .thenReturn(
            List.of(
                objectMapper.valueToTree(Map.of("key", "vehicleRegistration", "name", "Vehicle")),
                objectMapper.valueToTree(
                    Map.of("key", "businessRegistration", "name", "Business"))));
  }

  private static RequestPostProcessor user(String name, String... roles) {
    return Backoffice.through(
        jwt()
            .jwt(
                j ->
                    j.subject("sub-of-" + name)
                        .claim("preferred_username", name)
                        .claim("azp", Backoffice.CLIENT)
                        .claim("realm_access", Map.of("roles", List.of(roles))))
            .authorities(new RealmRoleAuthorities()));
  }

  private static RequestPostProcessor admin() {
    return user("admin", "openregistry-admin");
  }

  @Test
  void anAdministratorSeesTheServicesAndReviewers() throws Exception {
    assignmentStore.setAutomatic("vehicleRegistration", true, "admin", java.time.Instant.now());
    assignmentStore.setReviewer("marge", false, 7, "admin", java.time.Instant.now());

    mockMvc
        .perform(get("/api/admin/assignment").with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reviewerGroup").value("civil-servant"))
        .andExpect(jsonPath("$.services[0].key").value("businessRegistration"))
        .andExpect(jsonPath("$.services[0].automatic").value(false))
        .andExpect(jsonPath("$.services[1].key").value("vehicleRegistration"))
        .andExpect(jsonPath("$.services[1].automatic").value(true))
        .andExpect(
            jsonPath(
                "$.reviewers[?(@.username == 'marge')].available",
                org.hamcrest.Matchers.contains(false)))
        .andExpect(
            jsonPath(
                "$.reviewers[?(@.username == 'marge')].maxOpen",
                org.hamcrest.Matchers.contains(7)));
  }

  @Test
  void onlyAnAdministratorReachesThePage() throws Exception {
    mockMvc
        .perform(get("/api/admin/assignment"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mockMvc
        .perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mockMvc
        .perform(
            put("/api/admin/assignment/reviewers/homer")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":true,\"maxOpen\":99}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    for (RequestPostProcessor other :
        List.of(user("homer", "civil-servant", "statistics-viewer"), user("bart", "applicant"))) {
      mockMvc
          .perform(get("/api/admin/assignment").with(other))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      mockMvc
          .perform(
              put("/api/admin/assignment/services/vehicleRegistration")
                  .with(other)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"automatic\":true}"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      mockMvc
          .perform(
              put("/api/admin/assignment/reviewers/homer")
                  .with(other)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"available\":true,\"maxOpen\":99}"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
    }
    assertThat(assignmentStore.automaticServices()).isEmpty();
    assertThat(assignmentStore.reviewerSettings()).isEmpty();
  }

  @Test
  void anAdministratorTurnsAServiceOnAndOff() throws Exception {
    mockMvc
        .perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isNoContent());
    assertThat(assignmentStore.isAutomatic("vehicleRegistration")).isTrue();

    mockMvc
        .perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":false}"))
        .andExpect(status().isNoContent());
    assertThat(assignmentStore.isAutomatic("vehicleRegistration")).isFalse();
  }

  @Test
  void anUnknownServiceOrAMissingModeIsRefused() throws Exception {
    mockMvc
        .perform(
            put("/api/admin/assignment/services/noSuchService")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_service"));
    mockMvc
        .perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_mode"));
    assertThat(assignmentStore.automaticServices()).isEmpty();
  }

  @Test
  void aReviewerIsSetWithinTheLimits() throws Exception {
    mockMvc
        .perform(
            put("/api/admin/assignment/reviewers/marge")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":false,\"maxOpen\":12}"))
        .andExpect(status().isNoContent());
    assertThat(assignmentStore.reviewerSettings().get("marge"))
        .isEqualTo(new AssignmentStore.ReviewerSettings(false, 12));

    for (String body :
        List.of(
            "{\"available\":true,\"maxOpen\":0}",
            "{\"available\":true,\"maxOpen\":501}",
            "{\"available\":true}",
            "{\"maxOpen\":5}")) {
      mockMvc
          .perform(
              put("/api/admin/assignment/reviewers/marge")
                  .with(admin())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("invalid_reviewer"));
    }
    mockMvc
        .perform(
            put("/api/admin/assignment/reviewers/Not A Name")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":true,\"maxOpen\":5}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("invalid_username")));
    assertThat(assignmentStore.reviewerSettings())
        .containsExactly(Map.entry("marge", new AssignmentStore.ReviewerSettings(false, 12)));
  }
}
