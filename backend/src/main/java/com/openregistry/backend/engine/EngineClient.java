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
 * Calls {@code /engine-rest} as the service account. A new kind of call must first be allowed in
 * the engine's {@code BusinessAccountFilter}.
 */
@Component
public class EngineClient {

  private final RestClient restClient;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public EngineClient(RestClient engineRestClient) {
    this.restClient = engineRestClient;
  }

  public record ProcessInstanceRef(String id, String definitionKey) {}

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

  public List<String> findActive(String definitionKey) {
    return queryInstanceIds(Map.of("processDefinitionKey", definitionKey, "active", true));
  }

  /** Null when the case is unknown, ended or suspended. */
  public ProcessInstanceRef findActiveById(String processInstanceId) {
    try {
      JsonNode pi =
          restClient
              .get()
              .uri("/process-instance/{id}", processInstanceId)
              .retrieve()
              .body(JsonNode.class);
      if (pi == null || pi.path("suspended").asBoolean(false)) {
        return null;
      }
      // Definition ids can be bare UUIDs without the key, so the id's prefix is only a fallback.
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

  /** Also true for a suspended one. */
  public boolean runningInstanceExists(String processInstanceId) {
    try {
      JsonNode pi =
          restClient
              .get()
              .uri("/process-instance/{id}", processInstanceId)
              .retrieve()
              .body(JsonNode.class);
      return pi != null && !pi.path("id").asString("").isEmpty();
    } catch (HttpClientErrorException.NotFound e) {
      return false;
    }
  }

  /** Null when the version is unknown. */
  public String processDefinitionXml(String processDefinitionId) {
    try {
      JsonNode xml =
          restClient
              .get()
              .uri("/process-definition/{id}/xml", processDefinitionId)
              .retrieve()
              .body(JsonNode.class);
      return xml == null ? null : xml.path("bpmn20Xml").asText(null);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  /** Null when the version is unknown. */
  public String deploymentIdOf(String processDefinitionId) {
    try {
      JsonNode definition =
          restClient
              .get()
              .uri("/process-definition/{id}", processDefinitionId)
              .retrieve()
              .body(JsonNode.class);
      return definition == null ? null : definition.path("deploymentId").asText(null);
    } catch (HttpClientErrorException.NotFound e) {
      return null;
    }
  }

  /**
   * Null when the deployment has no such file. Applicants may not read deployments, so this must
   * run as the service account.
   */
  public byte[] deploymentResource(String deploymentId, String fileName) {
    JsonNode resources =
        restClient
            .get()
            .uri("/deployment/{id}/resources", deploymentId)
            .retrieve()
            .body(JsonNode.class);
    for (JsonNode resource : toList(resources)) {
      String name = resource.path("name").asText("");
      if (name.equals(fileName) || name.endsWith("/" + fileName)) {
        return restClient
            .get()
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

  /** Skips listeners and I/O mappings: a draft has started nothing that needs undoing. */
  public void deleteProcessInstance(String processInstanceId) {
    restClient
        .delete()
        .uri(
            "/process-instance/{id}?skipCustomListeners=true&skipIoMappings=true",
            processInstanceId)
        .retrieve()
        .toBodilessEntity();
  }

  private List<String> queryInstanceIds(Map<String, Object> queryBody) {
    JsonNode result =
        restClient.post().uri("/process-instance").body(queryBody).retrieve().body(JsonNode.class);
    List<String> ids = new ArrayList<>();
    if (result != null && result.isArray()) {
      result.forEach(pi -> ids.add(pi.path("id").asText()));
    }
    return ids;
  }

  private static final int PAGE_SIZE = 1000;

  public List<JsonNode> latestProcessDefinitions() {
    JsonNode result =
        restClient
            .get()
            .uri("/process-definition?latestVersion=true")
            .retrieve()
            .body(JsonNode.class);
    return toList(result);
  }

  /** Includes the copies that a sub-process incident leaves on its parent cases. */
  public List<JsonNode> openIncidents(int limit) {
    List<JsonNode> rows = new ArrayList<>();
    while (rows.size() < limit) {
      int first = rows.size();
      int max = Math.min(PAGE_SIZE, limit - first);
      List<JsonNode> page =
          toList(
              restClient
                  .get()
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

  public String getStringVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    return v == null || v.path("value").isNull() ? null : v.path("value").asText();
  }

  public Boolean getBooleanVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null || !v.path("value").isBoolean()) return null;
    return v.path("value").asBoolean();
  }

  /** Whatever JSON type the engine reports: a number may also come as formatted text. */
  public Object getRawVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null) return null;
    JsonNode value = v.path("value");
    if (value.isNumber()) return value.numberValue();
    if (value.isTextual()) return value.textValue();
    if (value.isBoolean()) return value.booleanValue();
    return null;
  }

  /** Null when the variable is missing. The engine sends the JSON document as text. */
  public JsonNode getJsonVariable(String processInstanceId, String name) {
    JsonNode v = getVariable(processInstanceId, name);
    if (v == null || v.path("value").isNull()) return null;
    try {
      return objectMapper.readTree(v.path("value").asText());
    } catch (tools.jackson.core.JacksonException e) {
      throw new IllegalStateException(
          "Variable " + name + " on PI " + processInstanceId + " is not valid JSON", e);
    }
  }

  private JsonNode getVariable(String processInstanceId, String name) {
    try {
      return restClient
          .get()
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
    restClient
        .put()
        .uri("/process-instance/{id}/variables/{name}", processInstanceId, name)
        .body(body)
        .retrieve()
        .toBodilessEntity();
  }

  /** {@code acceptLanguage} decides the case language, as in a start by a user. */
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
        restClient
            .post()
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

  /** {@code Resources.PROCESS_INSTANCE} of the engine. */
  public static final int PROCESS_INSTANCE = 8;

  /** {@code Resources.HISTORIC_PROCESS_INSTANCE} of the engine. */
  public static final int HISTORIC_PROCESS_INSTANCE = 20;

  /** Does nothing when the user already has a grant on it. */
  public void grantRead(String userId, int resourceType, String resourceId) {
    JsonNode existing =
        restClient
            .get()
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
    restClient.post().uri("/authorization/create").body(body).retrieve().toBodilessEntity();
  }

  public List<String> openTaskIds(String processInstanceId, String assignee) {
    JsonNode tasks =
        restClient
            .post()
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
    restClient
        .post()
        .uri("/task/{id}/assignee", taskId)
        .body(Map.of("userId", userId))
        .retrieve()
        .toBodilessEntity();
  }

  public enum ClaimOutcome {
    CLAIMED,
    /** For example because the reviewer left the group. */
    REFUSED,
    /** Someone else has the task, or it is no longer open. */
    TAKEN
  }

  /**
   * The engine's claim refuses a task someone took meanwhile, so a manual claim is never
   * overwritten.
   */
  public ClaimOutcome claimTask(String taskId, String userId) {
    try {
      restClient
          .post()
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
        restClient
            .post()
            .uri("/task")
            .body(Map.of("taskId", taskId))
            .retrieve()
            .body(JsonNode.class);
    return tasks != null
        && tasks.isArray()
        && tasks.size() == 1
        && !tasks.get(0).hasNonNull("assignee");
  }

  /**
   * {@code localCorrelationKeys} pick which of several waiting parties gets the message. False when
   * nothing waits for it.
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
      restClient.post().uri("/message").body(body).retrieve().toBodilessEntity();
      return true;
    } catch (HttpClientErrorException.BadRequest e) {
      return false;
    }
  }

  public boolean waitsForMessage(String processInstanceId, String messageName) {
    JsonNode waits =
        restClient
            .get()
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
