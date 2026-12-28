package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.util.List;
import java.util.stream.Stream;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.cibseven.connect.Connectors;
import org.cibseven.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.cibseven.spin.plugin.impl.SpinProcessEnginePlugin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Starts the whole application without Keycloak. Only the identity plugin calls Keycloak at
 * startup, so mocking it leaves the engine on its H2 users.
 */
@SpringBootTest
@ActiveProfiles("test")
class Cib7ContextSmokeTest {

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;

  @Test
  void contextLoadsAndDeploysProcesses() {
    assertNotNull(processEngine);
    assertEquals(1, countDecision("vehicle-auto-approval"));
    assertEquals(1, countDecision("business-auto-approval"));
  }

  @Test
  void eachServiceGetsItsOwnDeployment() {
    for (String service : new String[] {"vehicle-registration", "business-registration"}) {
      assertEquals(
          1,
          processEngine
              .getRepositoryService()
              .createDeploymentQuery()
              .deploymentName(service)
              .count(),
          "expected exactly one deployment named " + service);
    }
    assertEquals(
        0,
        processEngine
            .getRepositoryService()
            .createDeploymentQuery()
            .deploymentName("SpringAutoDeployment")
            .count(),
        "the starter's single-bundle auto-deploy must be off");
  }

  @Test
  void processAndItsDecisionsShareADeployment() {
    // Decisions are bound by deployment, so the DMN must be in the same one.
    String deploymentId =
        processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionKey("vehicleRegistration")
            .latestVersion()
            .singleResult()
            .getDeploymentId();
    assertEquals(
        1,
        processEngine
            .getRepositoryService()
            .createDecisionDefinitionQuery()
            .deploymentId(deploymentId)
            .count(),
        "vehicle-auto-approval must ship with the process");
  }

  @Test
  void starterRegistersConnectAndSpinAndTheOutboundCredentialsRideOnTheHttpConnector() {
    // Only the starter registers Connect and Spin, because they are on the classpath, and it wraps
    // the plugins in one composite.
    List<ProcessEnginePlugin> plugins =
        ((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration())
            .getProcessEnginePlugins().stream()
                .flatMap(
                    p ->
                        p instanceof CompositeProcessEnginePlugin c
                            ? c.getPlugins().stream()
                            : Stream.of(p))
                .toList();
    assertTrue(plugins.stream().anyMatch(ConnectProcessEnginePlugin.class::isInstance));
    assertTrue(plugins.stream().anyMatch(SpinProcessEnginePlugin.class::isInstance));
    assertEquals(
        1,
        Connectors.getConnector(Connectors.HTTP_CONNECTOR_ID).getRequestInterceptors().stream()
            .filter(OutboundCredentialsInterceptor.class::isInstance)
            .count());
  }

  private long countDecision(String decisionDefinitionKey) {
    return processEngine
        .getRepositoryService()
        .createDecisionDefinitionQuery()
        .decisionDefinitionKey(decisionDefinitionKey)
        .latestVersion()
        .count();
  }
}
