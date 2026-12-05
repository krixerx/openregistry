package com.openregistry.engine.casehistory;

import com.openregistry.engine.OutboundCredentialsInterceptor;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Posts one case's events to the backend's ingest, following no redirect and adding credentials
 * only by {@link OutboundCredentialsInterceptor#credentialFor}.
 */
@Component
public class CaseEventClient {

  static final String PATH = "/api/internal/case-history/events";

  /** What the backend answered; {@code expectedSeq} is set for a sequence gap. */
  public record Answer(int status, Long lastSeq, Long expectedSeq) {
    boolean accepted() {
      return status == 200;
    }

    boolean gap() {
      return status == 409 && expectedSeq != null;
    }
  }

  private final RestClient rest;
  private final URI endpoint;
  private final JsonMapper json = JsonMapper.builder().build();

  public CaseEventClient(
      @Qualifier("backendBaseUrl") String backendBaseUrl,
      OutboundCredentialsInterceptor credentials) {
    this.endpoint = URI.create(backendBaseUrl.replaceAll("/+$", "") + PATH);
    HttpClient http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(Duration.ofSeconds(15));
    this.rest =
        RestClient.builder()
            .requestFactory(factory)
            .requestInterceptor(
                (request, body, execution) -> {
                  request.getHeaders().remove(OutboundCredentialsInterceptor.API_KEY_HEADER);
                  request.getHeaders().remove(OutboundCredentialsInterceptor.INTERNAL_TOKEN_HEADER);
                  credentials
                      .credentialFor(request.getURI())
                      .ifPresent(h -> request.getHeaders().set(h.getKey(), h.getValue()));
                  return execution.execute(request, body);
                })
            .build();
  }

  Answer post(String caseId, List<CaseEventOutbox.Row> rows) {
    ObjectNode batch = json.createObjectNode();
    batch.put("processInstanceId", caseId);
    ArrayNode events = batch.putArray("events");
    rows.forEach(row -> events.add(json.readTree(row.payload())));
    String body = json.writeValueAsString(batch);
    return rest.post()
        .uri(endpoint)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange(
            (request, response) -> {
              int status = response.getStatusCode().value();
              JsonNode answer = read(response.getBody().readAllBytes());
              return new Answer(status, number(answer, "lastSeq"), number(answer, "expectedSeq"));
            });
  }

  private JsonNode read(byte[] body) {
    try {
      return body.length == 0 ? null : json.readTree(body);
    } catch (JacksonException e) {
      return null;
    }
  }

  private static Long number(JsonNode answer, String field) {
    return answer != null && answer.path(field).isIntegralNumber()
        ? answer.path(field).asLong()
        : null;
  }
}
