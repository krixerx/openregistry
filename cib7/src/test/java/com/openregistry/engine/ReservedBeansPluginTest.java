package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.HashMap;
import java.util.Map;
import org.cibseven.bpm.engine.ProcessEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A process variable named like a reserved bean does not replace it, in JUEL or in FreeMarker
 * (docs/security.md rule 2).
 */
@SpringBootTest
@ActiveProfiles("test")
class ReservedBeansPluginTest {

  private static final String EVIL = "http://attacker.example";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @Autowired
  @Qualifier("patchbayBaseUrl")
  private String patchbayBaseUrl;

  @Autowired
  @Qualifier("backendBaseUrl")
  private String backendBaseUrl;

  @Autowired
  @Qualifier("registryBaseUrl")
  private String registryBaseUrl;

  @Autowired
  @Qualifier("documentsBaseUrl")
  private String documentsBaseUrl;

  @Autowired
  @Qualifier("frontendBaseUrl")
  private String frontendBaseUrl;

  @Test
  void variablesCannotShadowReservedBeans() {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("reservedBeansTest")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("reserved-beans-test")
          .addClasspathResource("authz/reserved-beans-test.bpmn")
          .deploy();
    }

    Map<String, Object> hostile = new HashMap<>();
    hostile.put("patchbayBaseUrl", EVIL);
    hostile.put("backendBaseUrl", EVIL);
    hostile.put("registryBaseUrl", EVIL);
    hostile.put("documentsBaseUrl", EVIL);
    hostile.put("frontendBaseUrl", EVIL);
    String pi =
        processEngine
            .getRuntimeService()
            .startProcessInstanceByKey("reservedBeansTest", hostile)
            .getId();

    assertNotEquals(EVIL, patchbayBaseUrl);
    assertNotEquals(EVIL, backendBaseUrl);
    assertNotEquals(EVIL, registryBaseUrl);
    assertNotEquals(EVIL, documentsBaseUrl);
    assertEquals(backendBaseUrl, processEngine.getRuntimeService().getVariable(pi, "viaJuel"));
    assertEquals(
        registryBaseUrl, processEngine.getRuntimeService().getVariable(pi, "registryViaJuel"));
    assertEquals(
        patchbayBaseUrl + "|" + backendBaseUrl + "|" + registryBaseUrl + "|" + frontendBaseUrl,
        processEngine.getRuntimeService().getVariable(pi, "viaFreemarker"));
    assertEquals(
        documentsBaseUrl, processEngine.getRuntimeService().getVariable(pi, "documentsViaJuel"));
  }
}
