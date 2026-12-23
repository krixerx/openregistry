package com.openregistry.backend.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Thin typed wrapper over the engine's {@code /engine-rest} API — the only channel this
 * microservice uses to talk to the CIB seven engine. Replaces the embedded Java API ({@code
 * RuntimeService} / {@code RepositoryService}) the controllers used while they still lived inside
 * the engine module.
 *
 * <p>Mapping from the old Java API to REST:
 *
 * <ul>
 *   <li>{@code createProcessInstanceQuery().variableValueEquals(...)} → {@code POST
 *       /process-instance} with a {@code variables} filter
 *   <li>{@code getVariable(...)} → {@code GET /process-instance/{id}/variables/{name}
 *       ?deserializeValue=false}; Spin JSON variables arrive as type {@code Json} with the raw JSON
 *       document in {@code value}, parsed here with Jackson (no Spin dependency)
 *   <li>{@code setVariable(...)} → {@code PUT .../variables/{name}} with the matching engine type
 *       ({@code Json} round-trips as a Spin JSON value, so BPMN expressions like {@code .prop(...)}
 *       keep working)
 *   <li>{@code createMessageCorrelation(...).localVariableEquals(...)} → {@code POST /message} with
 *       {@code localCorrelationKeys}
 * </ul>
 */
@Component
public class EngineClient {

  private final RestClient rest;
  private final ObjectMapper mapper = new ObjectMapper();

  public EngineClient(RestClient engineRestClient) {
    this.rest = engineRestClient;
  }

  // --- process instance queries -----------------------------------------

  /** Active instance summary: id + the engine's definitionKey. */
  public record ProcessInstanceRef(String id, String definitionKey) {}

  /**
   * Active instances of {@code definitionKey} where the process variable {@code variableName}
   * equals {@code value}. The engine indexes variable equality, so this is the fast path for token
   * lookup.
   */
  public List<String> findActiveByVariable(
      String definitionKey, String variableName, String value) {
    Map<String, Object> body =
        Map.of(
            "processDefinitionKey",
            definitionKey,
            "active",
            true,
            "variables",
            List.of(
                Map.of(
                    "name", variableName,
                    "operator", "eq",
                    "value", value)));
    return queryInstanceIds(body);
  }

  /** All active instances of {@code definitionKey}. */
  public List<String> findActive(String definitionKey) {
    return queryInstanceIds(Map.of("processDefinitionKey", definitionKey, "active", true));
  }

  /**
   * The active instance with this exact id, or {@code null} when the id is unknown, ended, or
   * suspended — mirrors the old {@code processInstanceQuery().processInstanceId(id).active()}.
   */
  public ProcessInstanceRef findActiveById(String processInstanceId) {
    try {
      JsonNode pi =
          rest.get()
              .uri("/process-instance/{id}", processInstanceId)
              .retrieve()
              .body(JsonNode.class);
      if (pi == null || pi.path("suspended").asBoolean(false)) {
        return null;
      }
      // Use the definitionKey the engine already returns. CIB seven issues
      // bare-UUID definition ids (no key:version:deployment prefix), so the old
      // approach of splitting definitionId on ':' kept the whole UUID as the
      // "key" and every downstream key comparison (e.g. PaymentController)
      // silently missed. Fall back to the definitionId prefix only if the
      // definitionKey field is somehow absent.
      String key = pi.path("definitionKey").asText("");
      if (key.isBlank()) {
        String definitionId = pi.path("definitionId").asText("");
        key =
            definitionId.contains(":")
                ? definitionId.substring(0, definitionId.indexOf(':'))
                : definitionId;
      }
      return new ProcessInstanceRef(pi.path("id").asText(), key);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  /** Whether a process instance with this id is running (active or suspended). */
  public boolean runningInstanceExists(String processInstanceId) {
    try {
      JsonNode pi =
          rest.get()
              .uri("/process-instance/{id}", processInstanceId)
              .retrieve()
              .body(JsonNode.class);
      return pi != null && !pi.path("id").asString("").isEmpty();
    } catch (HttpClientErrorException.NotFound e) {
      return false;
    }
  }

  /** The BPMN XML of one process definition version, or {@code null} when it is unknown. */
  public String processDefinitionXml(String processDefinitionId) {
    try {
      JsonNode xml =
          rest.get()
              .uri("/process-definition/{id}/xml", processDefinitionId)
              .retrieve()
              .body(JsonNode.class);
      return xml == null ? null : xml.path("bpmn20Xml").asText(null);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  /** The deployment a process definition version came with, or {@code null} when it is unknown. */
  public String deploymentIdOf(String processDefinitionId) {
    try {
      JsonNode definition =
          rest.get()
              .uri("/process-definition/{id}", processDefinitionId)
              .retrieve()
              .body(JsonNode.class);
      return definition == null ? null : definition.path("deploymentId").asText(null);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  /**
   * The content of the deployment resource whose name ends in {@code /<fileName>} (or is {@code
   * fileName}), or {@code null} when the deployment has none. Read as the service account, which
   * the engine lets read deployments; applicants cannot.
   */
  public byte[] deploymentResource(String deploymentId, String fileName) {
    JsonNode resources =
        rest.get().uri("/deployment/{id}/resources", deploymentId).retrieve().body(JsonNode.class);
    for (JsonNode resource : toList(resources)) {
      String name = resource.path("name").asText("");
      if (name.equals(fileName) || name.endsWith("/" + fileName)) {
        return rest.get()
            .uri(
                "/deployment/{id}/resources/{resourceId}/data",
                deploymentId,
                resource.path("id").asText())
            .retrieve()
            .body(byte[].class);
      }
    }
    return null;
  }

  /**
   * Removes a running case from the engine. Listeners and I/O mappings are skipped: nothing a draft
   * could have triggered needs undoing.
   */
  public void deleteProcessInstance(String processInstanceId) {
    rest.delete()
        .uri(
            "/process-instance/{id}?skipCustomListeners=true&skipIoMappings=true",
            processInstanceId)
        .retrieve()
        .toBodilessEntity();
  }

  private List<String> queryInstanceIds(Map<String, Object> queryBody) {
    JsonNode result =
        rest.post().uri("/process-instance").body(queryBody).retrieve().body(JsonNode.class);
    List<String> ids = new ArrayList<>();
    if (result != null && result.isArray()) {
      result.forEach(pi -> ids.add(pi.path("id").asText()));
    }
    return ids;
  }

  // --- statistics ---------------------------------------------------------

  private static final int PAGE_SIZE = 1000;

  /** Latest version of every deployed process definition. */
  public List<JsonNode> latestProcessDefinitions() {
    JsonNode result =
        rest.get().uri("/process-definition?latestVersion=true").retrieve().body(JsonNode.class);
    return toList(result);
  }

  /**
   * Open incidents from the runtime, including the copies propagated to parent instances, capped at
   * {@code limit}.
   */
  public List<JsonNode> openIncidents(int limit) {
    List<JsonNode> rows = new ArrayList<>();
    while (rows.size() < limit) {
      int first = rows.size();
      int max = Math.min(PAGE_SIZE, limit - first);
      List<JsonNode> page =
          toList(
              rest.get()
                  .uri("/incident?firstResult={first}&maxResults={max}", first, max)
                  .retrieve()
                  .body(JsonNode.class));
      rows.addAll(page);
      if (page.size() < max) {
        break;
      }
    }
    return rows;
  }

  private static List<JsonNode> toList(JsonNode array) {
    List<JsonNode> rows = new ArrayList<>();
    if (array != null && array.isArray()) {
      array.forEach(rows::add);
    }
    return rows;
  }

  // --- variables ---------------------------------------------------------

  public String getStringVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    return v == null || v.path("value").isNull() ? null : v.path("value").asText();
  }

  public Boolean getBooleanVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null || !v.path("value").isBoolean()) return null;
    return v.path("value").asBoolean();
  }

  /**
   * The raw {@code value} field, whatever JSON type the engine reported — for variables like {@code
   * price} that may surface as a number or a locale-formatted string depending on which path wrote
   * them.
   */
  public Object getRawVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null) return null;
    JsonNode value = v.path("value");
    if (value.isNumber()) return value.numberValue();
    if (value.isTextual()) return value.textValue();
    if (value.isBoolean()) return value.booleanValue();
    return null;
  }

  /**
   * A Spin JSON ({@code type=Json}) variable parsed into a Jackson tree, or {@code null} when the
   * variable is missing or null. With {@code deserializeValue=false} the engine sends the raw JSON
   * document as a string in {@code value}.
   */
  public JsonNode getJsonVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null || v.path("value").isNull()) return null;
    try {
      return mapper.readTree(v.path("value").asText());
    } catch (tools.jackson.core.JacksonException e) {
      throw new IllegalStateException(
          "Variable " + name + " on PI " + processInstanceId + " is not valid JSON", e);
    }
  }

  private JsonNode getVariable(String processInstanceId, String name) {
    try {
      return rest.get()
          .uri(
              "/process-instance/{id}/variables/{name}?deserializeValue=false",
              processInstanceId,
              name)
          .retrieve()
          .body(JsonNode.class);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  public void setStringVariable(String processInstanceId, String name, String value) {
    putVariable(processInstanceId, name, Map.of("value", value, "type", "String"));
  }

  private void putVariable(String processInstanceId, String name, Map<String, Object> body) {
    rest.put()
        .uri("/process-instance/{id}/variables/{name}", processInstanceId, name)
        .body(body)
        .retrieve()
        .toBodilessEntity();
  }

  // --- assisted start -------------------------------------------------------

  /**
   * Starts the latest version of {@code definitionKey} as the service account with String and Json
   * variables; {@code acceptLanguage}, when set, decides the case language as for a user's start.
   */
  public String startProcess(
      String definitionKey,
      Map<String, String> strings,
      Map<String, JsonNode> jsons,
      String acceptLanguage) {
    Map<String, Object> variables = new LinkedHashMap<>();
    strings.forEach((name, value) -> variables.put(name, Map.of("value", value, "type", "String")));
    jsons.forEach(
        (name, value) -> variables.put(name, Map.of("value", value.toString(), "type", "Json")));
    JsonNode started =
        rest.post()
            .uri("/process-definition/key/{key}/start", definitionKey)
            .headers(
                headers -> {
                  if (acceptLanguage != null && !acceptLanguage.isBlank()) {
                    headers.set("Accept-Language", acceptLanguage);
                  }
                })
            .body(Map.of("variables", variables))
            .retrieve()
            .body(JsonNode.class);
    return started == null ? null : started.path("id").asString();
  }

  // --- case owner linking ------------------------------------------------

  /** Engine resource type of a running process instance ({@code Resources.PROCESS_INSTANCE}). */
  public static final int PROCESS_INSTANCE = 8;

  /** Engine resource type of a case's history ({@code Resources.HISTORIC_PROCESS_INSTANCE}). */
  public static final int HISTORIC_PROCESS_INSTANCE = 20;

  /** Gives {@code userId} READ on one resource, unless a grant for it already exists. */
  public void grantRead(String userId, int resourceType, String resourceId) {
    JsonNode existing =
        rest.get()
            .uri(
                b ->
                    b.path("/authorization/count")
                        .queryParam("type", 1)
                        .queryParam("userIdIn", userId)
                        .queryParam("resourceType", resourceType)
                        .queryParam("resourceId", resourceId)
                        .build())
            .retrieve()
            .body(JsonNode.class);
    if (existing != null && existing.path("count").asLong() > 0) {
      return;
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", 1);
    body.put("permissions", List.of("READ"));
    body.put("userId", userId);
    body.put("resourceType", resourceType);
    body.put("resourceId", resourceId);
    rest.post().uri("/authorization/create").body(body).retrieve().toBodilessEntity();
  }

  /** Ids of the instance's open tasks assigned to {@code assignee}. */
  public List<String> openTaskIds(String processInstanceId, String assignee) {
    JsonNode tasks =
        rest.post()
            .uri("/task")
            .body(Map.of("processInstanceId", processInstanceId, "assignee", assignee))
            .retrieve()
            .body(JsonNode.class);
    List<String> ids = new ArrayList<>();
    if (tasks != null) {
      tasks.forEach(task -> ids.add(task.path("id").asString()));
    }
    return ids;
  }

  public void setTaskAssignee(String taskId, String userId) {
    rest.post()
        .uri("/task/{id}/assignee", taskId)
        .body(Map.of("userId", userId))
        .retrieve()
        .toBodilessEntity();
  }

  // --- automatic reviewer assignment -------------------------------------------

  /** How a claim for a reviewer ended. */
  public enum ClaimOutcome {
    CLAIMED,
    /** The engine refused this reviewer, for example because they left the group. */
    REFUSED,
    /** Someone holds the task already, or it is no longer open. */
    TAKEN
  }

  /**
   * Claims the open, unassigned task {@code taskId} for {@code userId}. The engine's claim refuses
   * a task that someone took in the meantime, so a manual claim is never overwritten.
   */
  public ClaimOutcome claimTask(String taskId, String userId) {
    try {
      rest.post()
          .uri("/task/{id}/claim", taskId)
          .body(Map.of("userId", userId))
          .retrieve()
          .toBodilessEntity();
      return ClaimOutcome.CLAIMED;
    } catch (HttpClientErrorException.Forbidden e) {
      return isUnassigned(taskId) ? ClaimOutcome.REFUSED : ClaimOutcome.TAKEN;
    } catch (RestClientResponseException e) {
      if (isUnassigned(taskId)) {
        throw e;
      }
      return ClaimOutcome.TAKEN;
    }
  }

  private boolean isUnassigned(String taskId) {
    JsonNode tasks =
        rest.post().uri("/task").body(Map.of("taskId", taskId)).retrieve().body(JsonNode.class);
    return tasks != null
        && tasks.isArray()
        && tasks.size() == 1
        && !tasks.get(0).hasNonNull("assignee");
  }

  // --- message correlation ------------------------------------------------

  /**
   * Correlates {@code messageName} against the given process instance.
   *
   * @param localCorrelationKeys matched against execution-local variables — identifies WHICH
   *     waiting receive task inside a multi-instance subprocess is unblocked (the old {@code
   *     localVariableEquals})
   * @param processVariables set at process scope as part of the correlation
   * @return {@code false} when no execution is waiting for the message (the REST equivalent of
   *     {@code MismatchingMessageCorrelationException}, which the engine maps to 400)
   */
  public boolean correlateMessage(
      String messageName,
      String processInstanceId,
      Map<String, String> localCorrelationKeys,
      Map<String, Object> processVariables) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("messageName", messageName);
    body.put("processInstanceId", processInstanceId);
    if (localCorrelationKeys != null && !localCorrelationKeys.isEmpty()) {
      Map<String, Object> keys = new LinkedHashMap<>();
      localCorrelationKeys.forEach((k, v) -> keys.put(k, Map.of("value", v, "type", "String")));
      body.put("localCorrelationKeys", keys);
    }
    if (processVariables != null && !processVariables.isEmpty()) {
      Map<String, Object> vars = new LinkedHashMap<>();
      processVariables.forEach((k, v) -> vars.put(k, typedValue(v)));
      body.put("processVariables", vars);
    }
    try {
      rest.post().uri("/message").body(body).retrieve().toBodilessEntity();
      return true;
    } catch (HttpClientErrorException.BadRequest e) {
      return false;
    }
  }

  /** Whether the case waits for this message right now. */
  public boolean waitsForMessage(String processInstanceId, String messageName) {
    JsonNode waits =
        rest.get()
            .uri(
                "/event-subscription?processInstanceId={id}&eventType=message&eventName={name}",
                processInstanceId,
                messageName)
            .retrieve()
            .body(JsonNode.class);
    return waits != null && !waits.isEmpty();
  }

  private static Map<String, Object> typedValue(Object v) {
    if (v instanceof JsonNode json) return Map.of("value", json.toString(), "type", "Json");
    if (v instanceof Boolean b) return Map.of("value", b, "type", "Boolean");
    if (v instanceof Number n) return Map.of("value", n, "type", "Double");
    return Map.of("value", String.valueOf(v), "type", "String");
  }
}
