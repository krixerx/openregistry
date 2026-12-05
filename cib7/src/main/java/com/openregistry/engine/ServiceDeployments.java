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
 * Deploys each service's BPMN + DMN as its OWN named engine deployment, one per {@code
 * classpath:/processes/<service>/} folder. Replaces the Spring Boot starter's auto-deploy ({@code
 * camunda.bpm.auto-deployment-enabled: false} in application.yaml), which would bundle every
 * resource into a single "SpringAutoDeployment".
 *
 * <p>Why per-service deployments:
 *
 * <ul>
 *   <li><b>Independent versioning.</b> Duplicate filtering is evaluated per deployment name —
 *       editing one service's BPMN re-versions only that service; every other service's deployment
 *       is a filtered no-op. With the single-bundle starter deploy, unrelated definitions get
 *       re-versioned (or share one drift-prone deployment row).
 *   <li><b>A service always deploys whole.</b> Filtering runs with {@code deployChangedOnly=false}:
 *       when one file of a service changed, all of its files go into the new deployment. With
 *       {@code true} a changed BPMN would be deployed alone, and its business rule tasks, bound to
 *       their DMN by deployment, would fail with "no decision definition deployed". A latest
 *       deployment that lacks one of the service's files (left behind by the earlier {@code true})
 *       is repaired by deploying the service unfiltered.
 *   <li><b>Independent lifecycle.</b> A deployment is the engine's unit of rollback/deletion
 *       (cascade). One row per service means one service can be removed or rolled back in Cockpit
 *       without touching the others — matching the spec-first premise that the analyst's service
 *       folder is the unit of change.
 *   <li><b>{@code decisionRefBinding="deployment"} and {@code formRefBinding="deployment"} work
 *       correctly.</b> Business rule tasks bind to the decision table, and user tasks to the
 *       Camunda form ({@code .form}), that shipped in the SAME deployment as the process, so an
 *       in-flight case never silently picks up a newer DMN or form. That binding requires the
 *       service-scoped grouping this class creates.
 * </ul>
 *
 * <p>The folder name (= the spec folder name under {@code docs/business/services/}) becomes the
 * deployment name. The /service-builder skill emits into these folders under {@code
 * src/main/resources/processes/}; see its SKILL.md conventions.
 *
 * <p>A folder named in {@code openregistry.hidden-services} ({@code HIDDEN_SERVICES}) is not
 * deployed, and whatever the engine holds of it is deleted with its cases, so no list anywhere can
 * show it and no start can reach it.
 *
 * <p>Runs in {@code @PostConstruct} — during context refresh, after the engine bean exists and
 * before the HTTP port opens, so {@code /engine-rest} never serves a window with missing
 * definitions. Idempotent: re-running against an unchanged classpath creates no new versions.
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

    // service folder name -> (resource name inside the deployment -> resource)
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
   * Deletes everything the engine holds of the hidden services, with their cases and history: every
   * deployment named after a hidden folder or holding one of its process or decision keys. Refuses
   * before deleting anything when a hidden name is no service folder or a matched deployment also
   * holds a key of a visible service.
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

    RepositoryService repository = processEngine.getRepositoryService();
    Map<String, Set<String>> deploymentsByService = new TreeMap<>();
    Map<String, Set<String>> keysByService = new TreeMap<>();
    for (String service : hidden) {
      Set<String> keys = definitionKeys(services.get(service));
      keysByService.put(service, keys);
      Set<String> ids = new TreeSet<>();
      repository.createDeploymentQuery().deploymentName(service).list().stream()
          .map(Deployment::getId)
          .forEach(ids::add);
      for (String key : keys) {
        repository.createProcessDefinitionQuery().processDefinitionKey(key).list().stream()
            .map(ProcessDefinition::getDeploymentId)
            .forEach(ids::add);
        repository.createDecisionDefinitionQuery().decisionDefinitionKey(key).list().stream()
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
          repository.deleteDeployment(id, true, true, true);
        }
      }
      for (String key : keysByService.get(entry.getKey())) {
        long left =
            repository.createProcessDefinitionQuery().processDefinitionKey(key).count()
                + repository.createDecisionDefinitionQuery().decisionDefinitionKey(key).count();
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

  /** The process and decision ids declared in a service's BPMN and DMN files. */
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
    RepositoryService repository = processEngine.getRepositoryService();
    Set<String> keys = new HashSet<>();
    repository.createProcessDefinitionQuery().deploymentId(deploymentId).list().stream()
        .map(ProcessDefinition::getKey)
        .forEach(keys::add);
    repository.createDecisionDefinitionQuery().deploymentId(deploymentId).list().stream()
        .map(DecisionDefinition::getKey)
        .forEach(keys::add);
    return keys;
  }

  /**
   * Deploys one service's resources as the deployment named after it: nothing when no resource
   * changed, all of them when one did, and all of them unfiltered when the latest deployment is
   * missing one.
   */
  Deployment deploy(String service, Map<String, Resource> resources) throws IOException {
    RepositoryService repository = processEngine.getRepositoryService();
    DeploymentBuilder builder =
        repository.createDeployment().name(service).source("service-deployments");
    if (latestDeploymentHolds(service, resources.keySet())) {
      // Compare against the latest deployment with the same name; if any
      // resource changed, deploy every resource of the service together.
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
    RepositoryService repository = processEngine.getRepositoryService();
    List<Deployment> latest =
        repository
            .createDeploymentQuery()
            .deploymentName(service)
            .orderByDeploymentTime()
            .desc()
            .listPage(0, 1);
    if (latest.isEmpty()) {
      return true;
    }
    return new HashSet<>(repository.getDeploymentResourceNames(latest.get(0).getId()))
        .containsAll(resourceNames);
  }

  /** The immediate parent folder of a {@code processes/<service>/<file>} classpath resource. */
  private static String parentFolder(Resource resource) throws IOException {
    String url = resource.getURL().toString();
    int fileSlash = url.lastIndexOf('/');
    int folderSlash = url.lastIndexOf('/', fileSlash - 1);
    return url.substring(folderSlash + 1, fileSlash);
  }
}
