package com.openregistry.backend.forms;

import com.openregistry.backend.security.BackofficeAccessFilter;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Calls {@code /engine-rest} with the caller's own Bearer, so the engine's grants and variable
 * policy apply. Never the service account.
 */
@Component
public class CallerEngine {

  private static final Logger log = LoggerFactory.getLogger(CallerEngine.class);

  private final RestClient restClient;
  private final String backofficeIngressToken;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public CallerEngine(
      @Value("${app.engine-url}") String engineUrl,
      @Value("${app.backoffice.ingress-token}") String backofficeIngressToken) {
    HttpClient http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(Duration.ofSeconds(30));
    this.restClient =
        RestClient.builder().baseUrl(engineUrl + "/engine-rest").requestFactory(requests).build();
    this.backofficeIngressToken = backofficeIngressToken;
  }

  /**
   * Only for a request that brought it: the engine tells staff by group, the backend by role, and
   * these can differ.
   */
  private void forwardBackofficeProof(RestClient.RequestHeadersSpec<?> request) {
    RequestAttributes current = RequestContextHolder.getRequestAttributes();
    if (current != null
        && Boolean.TRUE.equals(
            current.getAttribute(
                BackofficeAccessFilter.THROUGH_BACKOFFICE, RequestAttributes.SCOPE_REQUEST))) {
      request.header(BackofficeAccessFilter.INGRESS_HEADER, backofficeIngressToken);
    }
  }

  /** Empty when the task does not exist or the caller may not see it. */
  public Optional<JsonNode> task(String bearer, String taskId) {
    try {
      return Optional.of(get(bearer, "/task/{id}", taskId));
    } catch (EngineException e) {
      if (e.status() == 404 || e.status() == 403) {
        return Optional.empty();
      }
      throw e;
    }
  }

  /** In person or through a group, also when the task is assigned. */
  public boolean isCandidate(String bearer, String taskId, String username) {
    JsonNode count =
        get(
            bearer,
            "/task/count?taskId={id}&candidateUser={user}&includeAssignedTasks=true",
            taskId,
            username);
    return count.path("count").asLong(0) > 0;
  }

  /** Newest first; of every case when {@code processInstanceId} is null. */
  public JsonNode tasks(String bearer, String processInstanceId) {
    return processInstanceId == null
        ? get(bearer, "/task?sortBy=created&sortOrder=desc")
        : get(
            bearer,
            "/task?processInstanceId={pi}&sortBy=created&sortOrder=desc",
            processInstanceId);
  }

  /**
   * The tasks assigned to the user, then the unassigned ones they are a candidate for; the engine
   * cannot ask for both at once.
   */
  public List<JsonNode> workableTasks(String bearer, String username) {
    JsonNode assigned =
        get(bearer, "/task?assignee={user}&sortBy=created&sortOrder=desc", username);
    JsonNode offered =
        get(
            bearer,
            "/task?candidateUser={user}&unassigned=true&sortBy=created&sortOrder=desc",
            username);
    List<JsonNode> tasks = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (JsonNode answer : List.of(assigned, offered)) {
      for (JsonNode task : answer) {
        if (seen.add(task.path("id").asString(""))) {
          tasks.add(task);
        }
      }
    }
    return tasks;
  }

  public JsonNode deployedForm(String bearer, String taskId) {
    return get(bearer, "/task/{id}/deployed-form", taskId);
  }

  /** As the engine's {@code {id, bpmn20Xml}} object. */
  public JsonNode processXml(String bearer, String processKey) {
    return get(bearer, "/process-definition/key/{key}/xml", processKey);
  }

  public void claim(String bearer, String taskId, String userId) {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("userId", userId);
    post(bearer, "/task/{id}/claim", body, null, taskId);
  }

  public JsonNode incidents(String bearer) {
    return get(bearer, "/incident?sortBy=incidentTimestamp&sortOrder=desc");
  }

  /** Empty when it does not exist or the caller may not see it. */
  public Optional<JsonNode> incident(String bearer, String incidentId) {
    try {
      return Optional.of(get(bearer, "/incident/{id}", incidentId));
    } catch (EngineException e) {
      if (e.status() == 404 || e.status() == 403) {
        return Optional.empty();
      }
      throw e;
    }
  }

  public void setJobRetries(String bearer, String jobId, int retries) {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("retries", retries);
    put(bearer, "/job/{id}/retries", body, jobId);
  }

  public JsonNode formVariables(String bearer, String taskId) {
    return get(bearer, "/task/{id}/form-variables?deserializeValues=false", taskId);
  }

  public JsonNode processDefinition(String bearer, String definitionId) {
    return get(bearer, "/process-definition/{id}", definitionId);
  }

  public void complete(String bearer, String taskId, ObjectNode variables) {
    ObjectNode body = objectMapper.createObjectNode();
    body.set("variables", variables);
    post(bearer, "/task/{id}/complete", body, null, taskId);
  }

  public void saveLocal(String bearer, String taskId, ObjectNode modifications) {
    ObjectNode body = objectMapper.createObjectNode();
    body.set("modifications", modifications);
    post(bearer, "/task/{id}/localVariables", body, null, taskId);
  }

  public JsonNode start(
      String bearer, String processKey, ObjectNode variables, String acceptLanguage) {
    ObjectNode body = objectMapper.createObjectNode();
    body.set("variables", variables);
    return post(bearer, "/process-definition/key/{key}/start", body, acceptLanguage, processKey);
  }

  private JsonNode get(String bearer, String uri, Object... vars) {
    try {
      RestClient.RequestHeadersSpec<?> request =
          restClient
              .get()
              .uri(uri, vars)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
              .accept(MediaType.APPLICATION_JSON);
      forwardBackofficeProof(request);
      String answer = request.retrieve().body(String.class);
      return answer == null ? objectMapper.createObjectNode() : objectMapper.readTree(answer);
    } catch (RestClientResponseException e) {
      throw EngineException.of(e, objectMapper);
    } catch (RestClientException e) {
      log.error("Engine call failed: {}", e.getClass().getSimpleName());
      throw EngineException.unavailable();
    }
  }

  private JsonNode post(
      String bearer, String uri, ObjectNode body, String acceptLanguage, Object... vars) {
    try {
      RestClient.RequestBodySpec request =
          restClient
              .post()
              .uri(uri, vars)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON);
      forwardBackofficeProof(request);
      if (acceptLanguage != null && !acceptLanguage.isBlank()) {
        request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
      }
      String answer =
          request.body(objectMapper.writeValueAsString(body)).retrieve().body(String.class);
      return answer == null || answer.isBlank()
          ? objectMapper.createObjectNode()
          : objectMapper.readTree(answer);
    } catch (RestClientResponseException e) {
      throw EngineException.of(e, objectMapper);
    } catch (RestClientException e) {
      log.error("Engine call failed: {}", e.getClass().getSimpleName());
      throw EngineException.unavailable();
    }
  }

  private void put(String bearer, String uri, ObjectNode body, Object... vars) {
    try {
      RestClient.RequestBodySpec request =
          restClient
              .put()
              .uri(uri, vars)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON);
      forwardBackofficeProof(request);
      request.body(objectMapper.writeValueAsString(body)).retrieve().toBodilessEntity();
    } catch (RestClientResponseException e) {
      throw EngineException.of(e, objectMapper);
    } catch (RestClientException e) {
      log.error("Engine call failed: {}", e.getClass().getSimpleName());
      throw EngineException.unavailable();
    }
  }

  /** The status is 502 when the engine cannot be reached. */
  public static final class EngineException extends RuntimeException {
    private final int status;
    private final String type;

    public EngineException(int status, String type, String message) {
      super(message);
      this.status = status;
      this.type = type;
    }

    public int status() {
      return status;
    }

    /** Such as {@code VariablePolicyViolation}, or null. */
    public String type() {
      return type;
    }

    static EngineException unavailable() {
      return new EngineException(502, null, "The engine could not be reached.");
    }

    static EngineException of(RestClientResponseException e, ObjectMapper objectMapper) {
      String message = null;
      String type = null;
      try {
        JsonNode body = objectMapper.readTree(e.getResponseBodyAsString());
        message = body.path("message").asString(null);
        type = body.path("type").asString(null);
      } catch (RuntimeException ignored) {
        // Not an error object of the engine.
      }
      return new EngineException(
          e.getStatusCode().value(),
          type,
          message == null ? "The engine refused the call." : message);
    }
  }
}
