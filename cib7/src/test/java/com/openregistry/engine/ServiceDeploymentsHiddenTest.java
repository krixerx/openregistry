package com.openregistry.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openregistry.engine.keycloak.KeycloakIdentityProvider;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.model.bpmn.Bpmn;
import org.cibseven.bpm.model.bpmn.BpmnModelInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Hiding a service deletes what the engine holds of it, cases included, and nothing of any other
 * service. Runs on probe processes in its own context, because it deletes deployments.
 */
@SpringBootTest(
    properties = {"openregistry.hidden-services=", "camunda.bpm.job-execution.enabled=false"})
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServiceDeploymentsHiddenTest {

  @MockitoBean private KeycloakIdentityProvider keycloakIdentityProvider;

  @Autowired private ProcessEngine processEngine;
  @Autowired private ServiceDeployments serviceDeployments;

  @Test
  void hiddenServiceLosesDefinitionsCasesAndHistoryWhileOthersStay() throws Exception {
    Map<String, Map<String, Resource>> services = new LinkedHashMap<>();
    services.put(
        "hidden-probe",
        resources("hidden-probe", waiting("hiddenProbe"), finishing("hiddenProbeDone")));
    services.put("visible-probe", resources("visible-probe", waiting("visibleProbe")));
    for (Map.Entry<String, Map<String, Resource>> service : services.entrySet()) {
      serviceDeployments.deploy(service.getKey(), service.getValue());
    }
    runtime().startProcessInstanceByKey("hiddenProbe");
    runtime().startProcessInstanceByKey("hiddenProbeDone");
    String visible = runtime().startProcessInstanceByKey("visibleProbe").getId();
    for (String key : Set.of("hiddenProbe", "hiddenProbeDone")) {
      assertEquals(
          1, history().createHistoricProcessInstanceQuery().processDefinitionKey(key).count());
    }

    serviceDeployments.removeHidden(services, Set.of("hidden-probe"));

    for (String key : Set.of("hiddenProbe", "hiddenProbeDone")) {
      assertEquals(
          0, repository().createProcessDefinitionQuery().processDefinitionKey(key).count());
      assertEquals(0, runtime().createProcessInstanceQuery().processDefinitionKey(key).count());
      assertEquals(
          0, history().createHistoricProcessInstanceQuery().processDefinitionKey(key).count());
    }
    assertEquals(0, repository().createDeploymentQuery().deploymentName("hidden-probe").count());
    assertEquals(1, runtime().createProcessInstanceQuery().processInstanceId(visible).count());
    assertEquals(
        1, processEngine.getTaskService().createTaskQuery().processInstanceId(visible).count());
  }

  @Test
  void hiddenKeyDeployedUnderAnotherNameIsRemovedToo() throws Exception {
    Map<String, Resource> resources = resources("renamed-probe", waiting("renamedProbe"));
    serviceDeployments.deploy("old-pack-name", resources);
    assertEquals(
        1,
        repository().createProcessDefinitionQuery().processDefinitionKey("renamedProbe").count());

    serviceDeployments.removeHidden(Map.of("renamed-probe", resources), Set.of("renamed-probe"));

    assertEquals(0, repository().createDeploymentQuery().deploymentName("old-pack-name").count());
    assertEquals(
        0,
        repository().createProcessDefinitionQuery().processDefinitionKey("renamedProbe").count());
  }

  @Test
  void deploymentHoldingAVisibleKeyStopsTheStartAndIsKept() throws Exception {
    Map<String, Resource> mixed = new LinkedHashMap<>();
    mixed.putAll(resources("mixed-hidden", waiting("mixedHidden")));
    mixed.putAll(resources("mixed-visible", waiting("mixedVisible")));
    serviceDeployments.deploy("mixed", mixed);
    Map<String, Resource> clean = resources("clean-probe", waiting("cleanProbe"));
    serviceDeployments.deploy("clean-probe", clean);
    Map<String, Map<String, Resource>> services =
        Map.of(
            "clean-probe", clean,
            "mixed-hidden", resources("mixed-hidden", waiting("mixedHidden")),
            "mixed-visible", resources("mixed-visible", waiting("mixedVisible")));

    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () -> serviceDeployments.removeHidden(services, Set.of("clean-probe", "mixed-hidden")));

    assertTrue(refused.getMessage().contains("mixedVisible"), refused.getMessage());
    assertEquals(1, repository().createDeploymentQuery().deploymentName("mixed").count());
    assertEquals(1, repository().createDeploymentQuery().deploymentName("clean-probe").count());
  }

  @Test
  void deploymentHoldingTwoHiddenServicesIsDeletedOnce() throws Exception {
    Map<String, Resource> first = resources("shared-one", waiting("sharedOne"));
    Map<String, Resource> second = resources("shared-two", waiting("sharedTwo"));
    Map<String, Resource> both = new LinkedHashMap<>(first);
    both.putAll(second);
    serviceDeployments.deploy("shared-legacy", both);

    serviceDeployments.removeHidden(
        Map.of("shared-one", first, "shared-two", second), Set.of("shared-one", "shared-two"));

    assertEquals(0, repository().createDeploymentQuery().deploymentName("shared-legacy").count());
  }

  @Test
  void unknownNameStopsTheStartBeforeDeletingAnything() throws Exception {
    Map<String, Resource> resources = resources("typo-probe", waiting("typoProbe"));
    serviceDeployments.deploy("typo-probe", resources);

    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () ->
                serviceDeployments.removeHidden(
                    Map.of("typo-probe", resources), Set.of("typo-probe", "typo-prob")));

    assertTrue(refused.getMessage().contains("[typo-prob]"), refused.getMessage());
    assertEquals(1, repository().createDeploymentQuery().deploymentName("typo-probe").count());
  }

  private static BpmnModelInstance waiting(String key) {
    return Bpmn.createExecutableProcess(key)
        .camundaHistoryTimeToLive(1)
        .startEvent()
        .userTask()
        .endEvent()
        .done();
  }

  private static BpmnModelInstance finishing(String key) {
    return Bpmn.createExecutableProcess(key)
        .camundaHistoryTimeToLive(1)
        .startEvent()
        .endEvent()
        .done();
  }

  private static Map<String, Resource> resources(String service, BpmnModelInstance... models) {
    Map<String, Resource> resources = new LinkedHashMap<>();
    for (BpmnModelInstance model : models) {
      String key = model.getDefinitions().getRootElements().iterator().next().getId();
      resources.put(
          "processes/" + service + "/" + key + ".bpmn",
          new ByteArrayResource(Bpmn.convertToString(model).getBytes(StandardCharsets.UTF_8)));
    }
    return resources;
  }

  private RepositoryService repository() {
    return processEngine.getRepositoryService();
  }

  private RuntimeService runtime() {
    return processEngine.getRuntimeService();
  }

  private HistoryService history() {
    return processEngine.getHistoryService();
  }
}
