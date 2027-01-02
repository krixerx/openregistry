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

/** Posts a case's events to the backend, following no redirect. */
@Component
public class CaseEventClient {

  static final String PATH = "/api/internal/case-history/events";

  /** {@code expectedSeq} is set only for a gap in the sequence. */
  public record Answer(int status, Long lastSeq, Long expectedSeq) {
    boolean accepted() {
      return status == 200;
    }

    boolean gap() {
      return status == 409 && expectedSeq != null;
    }
  }

  private final RestClient restClient;
  private final URI endpoint;
  private final JsonMapper jsonMapper = JsonMapper.builder().build();

  public CaseEventClient(
      @Qualifier("backendBaseUrl") String backendBaseUrl,
      OutboundCredentialsInterceptor outboundCredentialsInterceptor) {
    this.endpoint = URI.create(backendBaseUrl.replaceAll("/+$", "") + PATH);
    HttpClient http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(Duration.ofSeconds(15));
    this.restClient =
        RestClient.builder()
            .requestFactory(factory)
            .requestInterceptor(
                (request, body, execution) -> {
                  OutboundCredentialsInterceptor.CREDENTIAL_HEADERS.forEach(
                      request.getHeaders()::remove);
                  outboundCredentialsInterceptor
                      .credentialFor(request.getURI())
                      .ifPresent(h -> request.getHeaders().set(h.getKey(), h.getValue()));
                  return execution.execute(request, body);
                })
            .build();
  }

  Answer post(String caseId, List<CaseEventOutbox.Row> rows) {
    ObjectNode batch = jsonMapper.createObjectNode();
    batch.put("processInstanceId", caseId);
    ArrayNode events = batch.putArray("events");
    rows.forEach(row -> events.add(jsonMapper.readTree(row.payload())));
    String body = jsonMapper.writeValueAsString(batch);
    return restClient
        .post()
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
      return body.length == 0 ? null : jsonMapper.readTree(body);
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
