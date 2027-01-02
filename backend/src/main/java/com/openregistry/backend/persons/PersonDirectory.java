package com.openregistry.backend.persons;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The person registry, reached through Patchbay. Passes on only published refusals, and never logs
 * the body of an answer.
 */
@Component
public class PersonDirectory {

  private static final Logger log = LoggerFactory.getLogger(PersonDirectory.class);

  private static final Map<String, HttpStatus> REFUSALS =
      Map.of(
          "person_not_found", HttpStatus.NOT_FOUND,
          "person_exists", HttpStatus.CONFLICT,
          "invalid_personal_code", HttpStatus.BAD_REQUEST,
          "invalid_name", HttpStatus.BAD_REQUEST,
          "invalid_contacts", HttpStatus.BAD_REQUEST,
          "invalid_contact", HttpStatus.BAD_REQUEST,
          "two_primary_contacts", HttpStatus.BAD_REQUEST,
          "acting_user_required", HttpStatus.BAD_REQUEST);

  private final RestClient restClient;
  private final boolean writes;
  private final ObjectMapper objectMapper =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

  public PersonDirectory(
      @Value("${app.patchbay.url}") String patchbayUrl,
      @Value("${app.patchbay.api-key}") String apiKey,
      @Value("${app.persons.writes:true}") boolean writes) {
    HttpClient http =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(Duration.ofSeconds(10));
    this.restClient =
        RestClient.builder()
            .baseUrl(patchbayUrl)
            .requestFactory(requests)
            .requestInterceptor(new PatchbayKeyInterceptor(patchbayUrl, apiKey))
            .build();
    this.writes = writes;
  }

  public boolean acceptsWrites() {
    return writes;
  }

  public Optional<Person> find(String personalCode) {
    try {
      return Optional.of(call("person-find", Map.of("personalCode", personalCode)));
    } catch (PersonDirectoryException e) {
      if (e.status() == HttpStatus.NOT_FOUND) {
        return Optional.empty();
      }
      throw e;
    }
  }

  public Person create(
      String personalCode,
      String givenName,
      String familyName,
      List<Person.Contact> contacts,
      String actingUser) {
    requireWrites();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("personalCode", personalCode);
    body.put("givenName", givenName);
    body.put("familyName", familyName);
    body.put("contacts", contacts);
    body.put("actingUser", actingUser);
    return call("person-create", body);
  }

  /** Replaces every contact. */
  public Person update(
      String id,
      String givenName,
      String familyName,
      List<Person.Contact> contacts,
      String actingUser) {
    requireWrites();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("id", id);
    body.put("givenName", givenName);
    body.put("familyName", familyName);
    body.put("contacts", contacts);
    body.put("actingUser", actingUser);
    return call("person-update", body);
  }

  private void requireWrites() {
    if (!writes) {
      throw PersonDirectoryException.notSupported();
    }
  }

  private Person call(String integration, Map<String, Object> body) {
    String answer;
    try {
      answer =
          restClient
              .post()
              .uri("/api/v1/integrations/{slug}", integration)
              .contentType(MediaType.APPLICATION_JSON)
              .body(body)
              .retrieve()
              .body(String.class);
    } catch (RestClientResponseException e) {
      throw refusalOrFailure(integration, e);
    } catch (RestClientException e) {
      log.error("Person integration {} failed: {}", integration, e.getClass().getSimpleName());
      throw PersonDirectoryException.unavailable();
    }
    try {
      Person person = objectMapper.readValue(answer == null ? "" : answer, Person.class);
      if (person.id() == null || person.personalCode() == null) {
        throw new IllegalStateException("no id or personal code");
      }
      return person.contacts() == null
          ? new Person(
              person.id(),
              person.personalCode(),
              person.givenName(),
              person.familyName(),
              List.of())
          : person;
    } catch (JacksonException | IllegalStateException e) {
      log.error("Person integration {} answered a body that is not a person", integration);
      throw PersonDirectoryException.unavailable();
    }
  }

  private PersonDirectoryException refusalOrFailure(
      String integration, RestClientResponseException e) {
    String message = messageOf(e.getResponseBodyAsString());
    HttpStatus expected = message == null ? null : REFUSALS.get(message);
    if (expected != null && expected.value() == e.getStatusCode().value()) {
      if (expected != HttpStatus.NOT_FOUND) {
        log.warn("Person integration {} refused: {}", integration, message);
      }
      return new PersonDirectoryException(expected, message);
    }
    log.error(
        "Person integration {} failed with status {}", integration, e.getStatusCode().value());
    return PersonDirectoryException.unavailable();
  }

  private String messageOf(String body) {
    try {
      JsonNode message = objectMapper.readTree(body).get("message");
      return message != null && message.isString() ? message.asString() : null;
    } catch (JacksonException e) {
      return null;
    }
  }
}
