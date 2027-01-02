package com.openregistry.engine.authorization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.function.Supplier;
import org.cibseven.bpm.engine.AuthorizationException;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A user task's form is deployed with its process, and only those who may see the task can read it.
 */
@SpringBootTest
@ActiveProfiles("test")
class DeployedFormTest {

  private static final List<String> APPLICANT = List.of("applicant");

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private IdentityService identityService;

  @BeforeEach
  void deploy() {
    identityService = processEngine.getIdentityService();
    identityService.clearAuthentication();
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("deployedFormTest")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("deployed-form-test")
          .addClasspathResource("forms/deployed-form-test.bpmn")
          .addClasspathResource("processes/business-registration/business-details.form")
          .deploy();
    }
  }

  @AfterEach
  void logout() {
    identityService.clearAuthentication();
  }

  @Test
  void formDefinitionTableExists() {
    assertTrue(
        processEngine.getManagementService().getTableCount().containsKey("ACT_RE_CAMFORMDEF"));
  }

  @Test
  void taskCarriesTheFormRefAndNoFormKey() {
    Task task = startAndGetTask("bart");
    Task withForm =
        as(
            "bart",
            () ->
                processEngine
                    .getTaskService()
                    .createTaskQuery()
                    .taskId(task.getId())
                    .initializeFormKeys()
                    .singleResult());
    assertNull(withForm.getFormKey());
    assertEquals("business-details", withForm.getCamundaFormRef().getKey());
    assertEquals("deployment", withForm.getCamundaFormRef().getBinding());
  }

  @Test
  void assigneeGetsTheDeployedFormWithItsExtensions() {
    Task task = startAndGetTask("bart");
    JsonNode form = as("bart", () -> read(task.getId()));
    assertEquals("business-details", form.path("id").asText());
    assertEquals("businessRegistration", form.path("openregistry").path("process").asText());
    assertTrue(form.path("openregistry").path("texts").has("es"));
  }

  @Test
  void anotherApplicantGetsNoForm() {
    Task task = startAndGetTask("bart");
    assertThrows(AuthorizationException.class, () -> as("lisa", () -> read(task.getId())));
  }

  private Task startAndGetTask(String user) {
    String pi =
        as(
                user,
                () ->
                    processEngine.getRuntimeService().startProcessInstanceByKey("deployedFormTest"))
            .getId();
    return processEngine.getTaskService().createTaskQuery().processInstanceId(pi).singleResult();
  }

  private JsonNode read(String taskId) {
    try (InputStream in = processEngine.getFormService().getDeployedTaskForm(taskId)) {
      return objectMapper.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private <T> T as(String user, Supplier<T> action) {
    identityService.setAuthentication(user, APPLICANT);
    try {
      return action.get();
    } finally {
      identityService.clearAuthentication();
    }
  }
}
