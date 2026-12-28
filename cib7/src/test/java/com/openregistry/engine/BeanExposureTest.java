package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.ProcessEngineException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * An expression or template that names a bean outside the reserved ones fails, in JUEL and in
 * FreeMarker, which find beans in different ways (docs/cib7.md).
 */
@SpringBootTest(
    properties = {
      "INTERNAL_TASK_TOKEN=" + BeanExposureTest.SENTINEL,
      "BACKEND_URL=http://localhost:8085",
      "PATCHBAY_URL=http://localhost:8090"
    })
@ActiveProfiles("test")
class BeanExposureTest {

  static final String SENTINEL = "internal-token-sentinel-for-bean-exposure-test";

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @BeforeEach
  void deploy() {
    if (processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("beanProbeReserved")
            .count()
        == 0) {
      processEngine
          .getRepositoryService()
          .createDeployment()
          .name("bean-exposure-test")
          .addClasspathResource("authz/bean-exposure-test.bpmn")
          .deploy();
    }
  }

  @Test
  void reservedBeansStillResolve() {
    String pi =
        processEngine.getRuntimeService().startProcessInstanceByKey("beanProbeReserved").getId();
    String expected = "http://localhost:8085|http://localhost:8090|true";
    assertEquals(expected, processEngine.getRuntimeService().getVariable(pi, "viaJuel"));
    assertEquals(expected, processEngine.getRuntimeService().getVariable(pi, "viaFreemarker"));
  }

  @ParameterizedTest
  @CsvSource({
    "beanProbeJuelEnvironment, environment",
    "beanProbeJuelInterceptor, outboundCredentialsInterceptor",
    "beanProbeFreemarkerEnvironment, environment",
    "beanProbeFreemarkerInterceptor, outboundCredentialsInterceptor"
  })
  void otherBeansDoNotResolve(String processKey, String beanName) {
    ProcessEngineException refused =
        assertThrows(
            ProcessEngineException.class,
            () -> processEngine.getRuntimeService().startProcessInstanceByKey(processKey),
            processKey + " resolved the bean '" + beanName + "'");
    String message = String.valueOf(refused.getMessage());
    assertTrue(message.contains(beanName), message);
    assertTrue(!message.contains(SENTINEL), message);
  }
}
