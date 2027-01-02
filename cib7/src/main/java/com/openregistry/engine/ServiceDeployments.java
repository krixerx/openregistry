package com.openregistry.engine;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.repository.DecisionDefinition;
import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.repository.DeploymentBuilder;
import org.cibseven.bpm.engine.repository.ProcessDefinition;
import org.cibseven.bpm.model.bpmn.Bpmn;
import org.cibseven.bpm.model.bpmn.instance.Process;
import org.cibseven.bpm.model.dmn.Dmn;
import org.cibseven.bpm.model.dmn.instance.Decision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Deploys each folder under {@code processes/} as an engine deployment of its own, before the HTTP
 * port opens, and deletes the hidden services (docs/cib7.md, "Per-service deployments").
 */
@Component
public class ServiceDeployments {

  private static final Logger LOG = LoggerFactory.getLogger(ServiceDeployments.class);

  private static final String RESOURCE_PATTERN = "classpath*:processes/*/*.*";

  private final ProcessEngine processEngine;
  private final Set<String> hiddenServices;

  public ServiceDeployments(
      ProcessEngine processEngine,
      @Value("${openregistry.hidden-services:}") String hiddenServices) {
    this.processEngine = processEngine;
    this.hiddenServices =
        Arrays.stream(hiddenServices.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toCollection(TreeSet::new));
  }

  @PostConstruct
  public void deployServices() throws IOException {
    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    // Service folder to resource name to resource.
    Map<String, Map<String, Resource>> services = new TreeMap<>();
    for (Resource resource : resolver.getResources(RESOURCE_PATTERN)) {
      String filename = resource.getFilename();
      if (filename == null
          || !(filename.endsWith(".bpmn")
              || filename.endsWith(".dmn")
              || filename.endsWith(".form"))) {
        continue;
      }
      String service = parentFolder(resource);
      services
          .computeIfAbsent(service, k -> new TreeMap<>())
          .put("processes/" + service + "/" + filename, resource);
    }

    removeHidden(services, hiddenServices);
    for (Map.Entry<String, Map<String, Resource>> service : services.entrySet()) {
      if (!hiddenServices.contains(service.getKey())) {
        deploy(service.getKey(), service.getValue());
      }
    }
  }

  /**
   * Deletes the hidden services with their cases. Refuses before deleting anything when a name is
   * no service folder or a deployment also holds a key of a visible service.
   */
  void removeHidden(Map<String, Map<String, Resource>> services, Set<String> hidden)
      throws IOException {
    Set<String> unknown = new TreeSet<>(hidden);
    unknown.removeAll(services.keySet());
    if (!unknown.isEmpty()) {
      throw new IllegalStateException(
          "HIDDEN_SERVICES names no service folder: "
              + unknown
              + "; the folders are "
              + services.keySet());
    }

    Set<String> visibleKeys = new HashSet<>();
    for (Map.Entry<String, Map<String, Resource>> service : services.entrySet()) {
      if (!hidden.contains(service.getKey())) {
        visibleKeys.addAll(definitionKeys(service.getValue()));
      }
    }

    RepositoryService repositoryService = processEngine.getRepositoryService();
    Map<String, Set<String>> deploymentsByService = new TreeMap<>();
    Map<String, Set<String>> keysByService = new TreeMap<>();
    for (String service : hidden) {
      Set<String> keys = definitionKeys(services.get(service));
      keysByService.put(service, keys);
      Set<String> ids = new TreeSet<>();
      repositoryService.createDeploymentQuery().deploymentName(service).list().stream()
          .map(Deployment::getId)
          .forEach(ids::add);
      for (String key : keys) {
        repositoryService.createProcessDefinitionQuery().processDefinitionKey(key).list().stream()
            .map(ProcessDefinition::getDeploymentId)
            .forEach(ids::add);
        repositoryService.createDecisionDefinitionQuery().decisionDefinitionKey(key).list().stream()
            .map(DecisionDefinition::getDeploymentId)
            .forEach(ids::add);
      }
      for (String id : ids) {
        Set<String> shared = new TreeSet<>(deployedKeys(id));
        shared.retainAll(visibleKeys);
        if (!shared.isEmpty()) {
          throw new IllegalStateException(
              "Hidden service '"
                  + service
                  + "': deployment "
                  + id
                  + " also holds "
                  + shared
                  + " of a visible service; not deleting it");
        }
      }
      deploymentsByService.put(service, ids);
    }

    Set<String> deleted = new HashSet<>();
    for (Map.Entry<String, Set<String>> entry : deploymentsByService.entrySet()) {
      for (String id : entry.getValue()) {
        if (deleted.add(id)) {
          repositoryService.deleteDeployment(id, true, true, true);
        }
      }
      for (String key : keysByService.get(entry.getKey())) {
        long left =
            repositoryService.createProcessDefinitionQuery().processDefinitionKey(key).count()
                + repositoryService
                    .createDecisionDefinitionQuery()
                    .decisionDefinitionKey(key)
                    .count();
        if (left > 0) {
          throw new IllegalStateException(
              "Hidden service '" + entry.getKey() + "': '" + key + "' is still deployed");
        }
      }
      LOG.info(
          "Service '{}' is hidden: removed {} deployment(s) with their cases",
          entry.getKey(),
          entry.getValue().size());
    }
  }

  private static Set<String> definitionKeys(Map<String, Resource> resources) throws IOException {
    Set<String> keys = new TreeSet<>();
    for (Map.Entry<String, Resource> entry : resources.entrySet()) {
      try (InputStream in = entry.getValue().getInputStream()) {
        if (entry.getKey().endsWith(".bpmn")) {
          Bpmn.readModelFromStream(in).getModelElementsByType(Process.class).stream()
              .map(Process::getId)
              .forEach(keys::add);
        } else if (entry.getKey().endsWith(".dmn")) {
          Dmn.readModelFromStream(in).getModelElementsByType(Decision.class).stream()
              .map(Decision::getId)
              .forEach(keys::add);
        }
      }
    }
    return keys;
  }

  private Set<String> deployedKeys(String deploymentId) {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    Set<String> keys = new HashSet<>();
    repositoryService.createProcessDefinitionQuery().deploymentId(deploymentId).list().stream()
        .map(ProcessDefinition::getKey)
        .forEach(keys::add);
    repositoryService.createDecisionDefinitionQuery().deploymentId(deploymentId).list().stream()
        .map(DecisionDefinition::getKey)
        .forEach(keys::add);
    return keys;
  }

  /** Deploys nothing when no resource changed, and always the whole service when one did. */
  Deployment deploy(String service, Map<String, Resource> resources) throws IOException {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    DeploymentBuilder builder =
        repositoryService.createDeployment().name(service).source("service-deployments");
    if (latestDeploymentHolds(service, resources.keySet())) {
      // False means all files, not only the changed ones, which could not find their DMN.
      builder.enableDuplicateFiltering(false);
    } else {
      LOG.warn(
          "Service '{}': the latest deployment lacks some of {}; deploying the whole service again",
          service,
          resources.keySet());
    }
    for (Map.Entry<String, Resource> entry : resources.entrySet()) {
      builder.addInputStream(entry.getKey(), entry.getValue().getInputStream());
    }
    Deployment deployment = builder.deploy();
    LOG.info(
        "Service '{}': deployment {} with {} resource(s)",
        service,
        deployment.getId(),
        resources.size());
    return deployment;
  }

  /** True when there is no deployment yet, or the latest one contains every given resource. */
  private boolean latestDeploymentHolds(String service, Set<String> resourceNames) {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    List<Deployment> latest =
        repositoryService
            .createDeploymentQuery()
            .deploymentName(service)
            .orderByDeploymentTime()
            .desc()
            .listPage(0, 1);
    if (latest.isEmpty()) {
      return true;
    }
    return new HashSet<>(repositoryService.getDeploymentResourceNames(latest.get(0).getId()))
        .containsAll(resourceNames);
  }

  private static String parentFolder(Resource resource) throws IOException {
    String url = resource.getURL().toString();
    int fileSlash = url.lastIndexOf('/');
    int folderSlash = url.lastIndexOf('/', fileSlash - 1);
    return url.substring(folderSlash + 1, fileSlash);
  }
}
