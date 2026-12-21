package com.openregistry.backend.services;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.forms.CallerEngine;
import com.openregistry.backend.forms.CallerEngine.EngineException;
import com.openregistry.backend.security.RealmRoleAuthorities;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** A service's flow model through the real filter chain, with the engine faked. */
@SpringBootTest
@AutoConfigureMockMvc
class ServiceModelControllerTest {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockitoBean CallerEngine engine;
  @MockitoBean EngineClient engineClient;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  private static RequestPostProcessor bart() {
    return jwt()
        .jwt(
            j ->
                j.claim("preferred_username", "bart")
                    .claim("realm_access", Map.of("roles", List.of("applicant"))))
        .authorities(new RealmRoleAuthorities());
  }

  @Test
  void theModelOfAServiceIsItsStepsAndFlows() throws Exception {
    ObjectNode xml = json.createObjectNode();
    xml.put(
        "bpmn20Xml",
        "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\">"
            + "<bpmn:process id=\"testCases\" name=\"Test cases\">"
            + "<bpmn:startEvent id=\"Start\"/>"
            + "<bpmn:sequenceFlow id=\"F1\" sourceRef=\"Start\" targetRef=\"End\"/>"
            + "<bpmn:endEvent id=\"End\" name=\"Done\"/>"
            + "</bpmn:process></bpmn:definitions>");
    when(engine.processXml(anyString(), eq("testCases"))).thenReturn(xml);

    mvc.perform(get("/api/services/{key}/model", "testCases").with(bart()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Test cases"))
        .andExpect(jsonPath("$.steps[1].name").value("Done"))
        .andExpect(jsonPath("$.flows[0].target").value("End"))
        .andExpect(jsonPath("$.bpmn20Xml").doesNotExist());
  }

  @Test
  void aServiceTheCallerMayNotReadIsNotFound() throws Exception {
    when(engine.processXml(anyString(), eq("hidden")))
        .thenThrow(new EngineException(404, "InvalidRequestException", "No matching definition"));

    mvc.perform(get("/api/services/{key}/model", "hidden").with(bart()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }

  @Test
  void aMalformedKeyIsNotFoundAndAsksTheEngineNothing() throws Exception {
    mvc.perform(get("/api/services/{key}/model", "1bad").with(bart()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));

    verify(engine, never()).processXml(anyString(), anyString());
  }

  @Test
  void noTokenIsUnauthorized() throws Exception {
    mvc.perform(get("/api/services/{key}/model", "testCases")).andExpect(status().isUnauthorized());
  }
}
