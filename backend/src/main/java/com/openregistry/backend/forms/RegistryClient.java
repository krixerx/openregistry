package com.openregistry.backend.forms;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The functions the backend may call as {@code registry_backend}: a case record's read, draft,
 * submit and draft deletion, and the certificate register's check, read and withdrawal. Only the
 * registry's published refusals are passed on.
 */
@Component
public class RegistryClient {

  private static final Logger log = LoggerFactory.getLogger(RegistryClient.class);
  private static final Pattern ENTITY = Pattern.compile("^[a-z][a-z0-9-]{0,40}$");

  private final RestClient rest;
  private final ObjectMapper json = new ObjectMapper();

  public RegistryClient(
      @Value("${app.registry.url}") String registryUrl,
      @Value("${app.registry.backend-token}") String token) {
    HttpClient http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(Duration.ofSeconds(10));
    this.rest =
        RestClient.builder()
            .baseUrl(registryUrl)
            .requestFactory(requests)
            .requestInterceptor(new RegistryBearerInterceptor(registryUrl, token))
            .build();
  }

  /** The case record, or empty when the registry holds none for this case. */
  public Optional<ObjectNode> get(String entity, String caseId) {
    return found(function("get", entity), Map.of("case_id", caseId));
  }

  public ObjectNode saveDraft(String entity, String caseId, ObjectNode row) {
    return call(function("save_draft", entity), Map.of("case_id", caseId, "row", row));
  }

  public ObjectNode submit(
      String entity, String caseId, String operationId, ObjectNode meta, ObjectNode row) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("case_id", caseId);
    body.put("operation_id", operationId);
    body.put("meta", meta);
    body.put("row", row);
    return call(function("submit", entity), body);
  }

  /** How deleting a draft record came out. */
  public enum Deleted {
    DELETED,
    NONE,
    SUBMITTED
  }

  public Deleted deleteDraft(String entity, String caseId) {
    try {
      call(function("delete_draft", entity), Map.of("case_id", caseId));
      return Deleted.DELETED;
    } catch (RegistryException e) {
      return switch (e.kind()) {
        case NOT_FOUND -> Deleted.NONE;
        case SUBMITTED -> Deleted.SUBMITTED;
        default -> throw e;
      };
    }
  }

  /** What anyone holding a certificate's token may know, or empty when no entry has the token. */
  public Optional<ObjectNode> verifyCertificate(String token) {
    return found("verify_certificate", Map.of("token", token));
  }

  /** The certificate issued for a case, without its token. */
  public Optional<ObjectNode> certificate(String caseId) {
    return found("get_certificate", Map.of("case_id", caseId));
  }

  public ObjectNode withdrawCertificate(String caseId, String by, String reason) {
    return call("withdraw_certificate", Map.of("case_id", caseId, "by", by, "reason", reason));
  }

  private Optional<ObjectNode> found(String function, Map<String, Object> body) {
    try {
      return Optional.of(call(function, body));
    } catch (RegistryException e) {
      if (e.kind() == RegistryException.Kind.NOT_FOUND) {
        return Optional.empty();
      }
      throw e;
    }
  }

  private static String function(String operation, String entity) {
    if (entity == null || !ENTITY.matcher(entity).matches()) {
      throw new IllegalArgumentException("not a registry entity: " + entity);
    }
    return operation + "_" + entity.replace('-', '_');
  }

  private ObjectNode call(String function, Map<String, Object> body) {
    String answer;
    try {
      answer =
          rest.post()
              .uri("/rpc/{function}", function)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON)
              .body(json.writeValueAsString(body))
              .retrieve()
              .body(String.class);
    } catch (RestClientResponseException e) {
      throw refusalOrFailure(function, e);
    } catch (RestClientException e) {
      log.error("Registry function {} failed: {}", function, e.getClass().getSimpleName());
      throw new RegistryException(RegistryException.Kind.UNAVAILABLE, "registry_unavailable");
    }
    JsonNode node;
    try {
      node = answer == null ? null : json.readTree(answer);
    } catch (RuntimeException e) {
      node = null;
    }
    if (!(node instanceof ObjectNode row)) {
      log.error("Registry function {} answered something other than an object", function);
      throw new RegistryException(RegistryException.Kind.UNAVAILABLE, "registry_unavailable");
    }
    return row;
  }

  private RegistryException refusalOrFailure(String function, RestClientResponseException e) {
    int status = e.getStatusCode().value();
    String message = null;
    String details = null;
    try {
      JsonNode body = json.readTree(e.getResponseBodyAsString());
      message = body.path("message").asString(null);
      details = body.path("details").asString(null);
    } catch (RuntimeException ignored) {
      // Not PostgREST's error object: a failure like any other.
    }
    if (status == 404 && "not_found".equals(message)) {
      return new RegistryException(RegistryException.Kind.NOT_FOUND, "not_found");
    }
    if (status == 409 && "submitted".equals(message)) {
      return new RegistryException(RegistryException.Kind.SUBMITTED, "submitted");
    }
    if (status == 409 && "consumed".equals(message)) {
      return new RegistryException(RegistryException.Kind.CONSUMED, "consumed");
    }
    if (status == 409 && "withdrawn".equals(message)) {
      return new RegistryException(RegistryException.Kind.WITHDRAWN, "withdrawn");
    }
    if (status == 400 && message != null && message.matches("invalid_(row|key|meta|reason)")) {
      log.warn("Registry function {} refused the values: {} {}", function, message, details);
      return new RegistryException(
          RegistryException.Kind.INVALID, details == null ? message : message + ": " + details);
    }
    log.error("Registry function {} answered {}", function, status);
    return new RegistryException(RegistryException.Kind.UNAVAILABLE, "registry_unavailable");
  }
}
