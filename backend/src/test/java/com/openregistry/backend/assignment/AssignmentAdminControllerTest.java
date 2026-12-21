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
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** The assignment admin endpoints through the real filter chains: administrators only. */
@SpringBootTest(properties = "app.assignment.reviewer-group=civil-servant")
@AutoConfigureMockMvc
class AssignmentAdminControllerTest {

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired ObjectMapper json;
  @Autowired AssignmentStore store;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @BeforeEach
  void setUp() {
    jdbc.update("delete from assignment_record");
    jdbc.update("delete from assignment_reviewer");
    jdbc.update("delete from assignment_service");
    when(engine.latestProcessDefinitions())
        .thenReturn(
            List.of(
                json.valueToTree(Map.of("key", "vehicleRegistration", "name", "Vehicle")),
                json.valueToTree(Map.of("key", "businessRegistration", "name", "Business"))));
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
    store.setAutomatic("vehicleRegistration", true, "admin", java.time.Instant.now());
    store.setReviewer("marge", false, 7, "admin", java.time.Instant.now());

    mvc.perform(get("/api/admin/assignment").with(admin()))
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
    mvc.perform(get("/api/admin/assignment"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    mvc.perform(
            put("/api/admin/assignment/reviewers/homer")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":true,\"maxOpen\":99}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("unauthorized"));
    for (RequestPostProcessor other :
        List.of(user("homer", "civil-servant", "statistics-viewer"), user("bart", "applicant"))) {
      mvc.perform(get("/api/admin/assignment").with(other))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      mvc.perform(
              put("/api/admin/assignment/services/vehicleRegistration")
                  .with(other)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"automatic\":true}"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
      mvc.perform(
              put("/api/admin/assignment/reviewers/homer")
                  .with(other)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"available\":true,\"maxOpen\":99}"))
          .andExpect(status().isForbidden())
          .andExpect(jsonPath("$.code").value("forbidden"));
    }
    assertThat(store.automaticServices()).isEmpty();
    assertThat(store.reviewerSettings()).isEmpty();
  }

  @Test
  void anAdministratorTurnsAServiceOnAndOff() throws Exception {
    mvc.perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isNoContent());
    assertThat(store.isAutomatic("vehicleRegistration")).isTrue();

    mvc.perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":false}"))
        .andExpect(status().isNoContent());
    assertThat(store.isAutomatic("vehicleRegistration")).isFalse();
  }

  @Test
  void anUnknownServiceOrAMissingModeIsRefused() throws Exception {
    mvc.perform(
            put("/api/admin/assignment/services/noSuchService")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"automatic\":true}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("unknown_service"));
    mvc.perform(
            put("/api/admin/assignment/services/vehicleRegistration")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_mode"));
    assertThat(store.automaticServices()).isEmpty();
  }

  @Test
  void aReviewerIsSetWithinTheLimits() throws Exception {
    mvc.perform(
            put("/api/admin/assignment/reviewers/marge")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":false,\"maxOpen\":12}"))
        .andExpect(status().isNoContent());
    assertThat(store.reviewerSettings().get("marge"))
        .isEqualTo(new AssignmentStore.ReviewerSettings(false, 12));

    for (String body :
        List.of(
            "{\"available\":true,\"maxOpen\":0}",
            "{\"available\":true,\"maxOpen\":501}",
            "{\"available\":true}",
            "{\"maxOpen\":5}")) {
      mvc.perform(
              put("/api/admin/assignment/reviewers/marge")
                  .with(admin())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("invalid_reviewer"));
    }
    mvc.perform(
            put("/api/admin/assignment/reviewers/Not A Name")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":true,\"maxOpen\":5}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("invalid_username")));
    assertThat(store.reviewerSettings())
        .containsExactly(Map.entry("marge", new AssignmentStore.ReviewerSettings(false, 12)));
  }
}
