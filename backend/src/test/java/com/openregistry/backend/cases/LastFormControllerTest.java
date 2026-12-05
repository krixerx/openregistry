package com.openregistry.backend.cases;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.CompletedTask;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The last completed form of a case through the real filter chains: the starter and civil servants
 * get the form of the case's own process version, everyone else learns nothing about the case.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LastFormControllerTest {

  private static final String PI = "pi-case";
  private static final String DEFINITION = "def-v1";
  private static final String BPMN =
      """
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                        xmlns:camunda="http://camunda.org/schema/1.0/bpmn">
        <bpmn:process id="vehicleRegistration">
          <bpmn:userTask id="Task_SubmitDetails" camunda:formRef="owner-vehicle"
                         camunda:formRefBinding="deployment" />
        </bpmn:process>
      </bpmn:definitions>
      """;
  private static final byte[] FORM =
      "{\"id\":\"owner-vehicle\",\"type\":\"default\",\"components\":[]}"
          .getBytes(StandardCharsets.UTF_8);

  @Autowired MockMvc mvc;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @BeforeEach
  void setUp() {
    when(engine.getHistoricStartUserId(PI)).thenReturn("bart");
    when(engine.historicProcessInstanceExists(PI)).thenReturn(true);
    when(engine.lastCompletedTask(PI))
        .thenReturn(new CompletedTask("Task_SubmitDetails", DEFINITION));
    when(engine.processDefinitionXml(DEFINITION)).thenReturn(BPMN);
    when(engine.deploymentIdOf(DEFINITION)).thenReturn("dep-1");
    when(engine.deploymentResource("dep-1", "owner-vehicle.form")).thenReturn(FORM);
  }

  private static JwtRequestPostProcessor user(String name) {
    return jwt().jwt(j -> j.claim("preferred_username", name));
  }

  private static JwtRequestPostProcessor civilServant() {
    return jwt()
        .jwt(
            j ->
                j.claim("preferred_username", "homer")
                    .claim("realm_access", Map.of("roles", List.of("civil-servant"))));
  }

  @Test
  void starterGetsTheFormOfTheCasesOwnVersion() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", PI).with(user("bart")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("owner-vehicle"));

    verify(engine).deploymentIdOf(DEFINITION);
  }

  @Test
  void civilServantGetsTheFormOfAnyExistingCase() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", PI).with(civilServant()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("owner-vehicle"));
  }

  @Test
  void anotherApplicantGets404AndNoFormIsRead() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", PI).with(user("lisa")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(engine, never()).deploymentResource(anyString(), anyString());
  }

  @Test
  void unknownCaseGets404LikeAForbiddenOne() throws Exception {
    when(engine.historicProcessInstanceExists("pi-unknown")).thenReturn(false);

    mvc.perform(get("/api/cases/{pi}/last-form", "pi-unknown").with(civilServant()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void caseWithoutACompletedTaskGets404() throws Exception {
    when(engine.lastCompletedTask(PI)).thenReturn(null);

    mvc.perform(get("/api/cases/{pi}/last-form", PI).with(user("bart")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void requestWithoutJwtIs401() throws Exception {
    mvc.perform(get("/api/cases/{pi}/last-form", PI)).andExpect(status().isUnauthorized());

    verify(engine, never()).lastCompletedTask(anyString());
  }

  @Test
  void formRefIsReadWithoutDoctypes() {
    assertEquals("owner-vehicle", LastFormController.formRef(BPMN, "Task_SubmitDetails"));
    assertNull(LastFormController.formRef(BPMN, "Task_Other"));
    String withDoctype =
        "<?xml version=\"1.0\"?><!DOCTYPE d [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" + BPMN;
    assertNull(LastFormController.formRef(withDoctype, "Task_SubmitDetails"));
  }

  @Test
  void aFormRefOutsideTheFormIdPatternIsNotFollowed() {
    String odd = BPMN.replace("owner-vehicle", "../../secret");
    assertNull(LastFormController.formRef(odd, "Task_SubmitDetails"));
  }
}
