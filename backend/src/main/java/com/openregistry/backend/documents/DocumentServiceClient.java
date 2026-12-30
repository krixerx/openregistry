package com.openregistry.backend.documents;

import com.openregistry.backend.documents.StoredDocument.Owner;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Calls the document service as the backend. It does not know who may see a document, so the caller
 * checks that first. Any failure but a refusal or a missing document is a 503.
 */
@Component
public class DocumentServiceClient {

  private static final Logger LOG = LoggerFactory.getLogger(DocumentServiceClient.class);

  /** The service's limit for one search. */
  static final int MAX_OWNERS = 1000;

  private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,255}");

  private final RestClient rest;
  private final RestClient rendering;

  public DocumentServiceClient(
      @Value("${app.documents.url}") String url, @Value("${app.documents.token}") String token) {
    HttpClient http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    this.rest = client(url, token, http, Duration.ofSeconds(30));
    // The document service itself waits up to 45 seconds for a PDF.
    this.rendering = client(url, token, http, Duration.ofSeconds(60));
  }

  private static RestClient client(String url, String token, HttpClient http, Duration timeout) {
    JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
    requests.setReadTimeout(timeout);
    return RestClient.builder()
        .baseUrl(url)
        .requestFactory(requests)
        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .build();
  }

  public UploadLink uploadLink(String userId, String filename, String contentType, long size) {
    return post(
            "/v1/uploads/link",
            new LinkRequest(userId, filename, contentType, size),
            UploadLink.class)
        .getBody();
  }

  /** The storage key of the staged file. */
  public String stage(
      String userId, String filename, String contentType, String category, String base64) {
    return post(
            "/v1/uploads/stage",
            new StageRequest(userId, filename, contentType, category, base64),
            Staged.class)
        .getBody()
        .pendingKey();
  }

  public String fileUpload(
      String caseId, String pendingKey, String category, String filename, String contentType) {
    return filed(
        "/v1/uploads/file",
        new FileRequest(Owner.ofCase(caseId), pendingKey, category, filename, contentType));
  }

  public String store(
      String caseId, String category, String filename, String contentType, String base64) {
    return filed(
        "/v1/documents/store",
        new StoreRequest(Owner.ofCase(caseId), category, filename, contentType, base64));
  }

  /**
   * A PDF from an approved template. The owner has one document for each request key; without a key
   * or a language the service uses its defaults.
   */
  public String create(NewDocument document) {
    return post(rendering, "/v1/documents", document, FiledId.class).getBody().id();
  }

  public void importRecord(OldRecord row) {
    filed("/v1/documents/import", row);
  }

  public Optional<StoredDocument> find(String id) {
    if (id == null || !ID.matcher(id).matches()) {
      return Optional.empty();
    }
    return found(() -> rest.get().uri("/v1/documents/{id}", id), StoredDocument.class);
  }

  public Optional<DownloadUrl> downloadLink(String id) {
    if (id == null || !ID.matcher(id).matches()) {
      return Optional.empty();
    }
    return found(() -> rest.post().uri("/v1/documents/{id}/download-link", id), DownloadUrl.class);
  }

  /** Oldest first within each {@link #MAX_OWNERS} cases. */
  public List<StoredDocument> ofCases(List<String> caseIds) {
    List<StoredDocument> all = new ArrayList<>();
    for (int from = 0; from < caseIds.size(); from += MAX_OWNERS) {
      List<Owner> owners =
          caseIds.subList(from, Math.min(from + MAX_OWNERS, caseIds.size())).stream()
              .map(Owner::ofCase)
              .toList();
      all.addAll(
          post("/v1/documents/search", new SearchRequest(owners), SearchResult.class)
              .getBody()
              .documents());
    }
    return all;
  }

  /** The document's id, the same when the request is repeated. */
  private String filed(String path, Object body) {
    return post(path, body, FiledId.class).getBody().id();
  }

  private <T> ResponseEntity<T> post(String path, Object body, Class<T> type) {
    return post(rest, path, body, type);
  }

  private static <T> ResponseEntity<T> post(
      RestClient client, String path, Object body, Class<T> type) {
    try {
      return answered(
          client
              .post()
              .uri(path)
              .contentType(MediaType.APPLICATION_JSON)
              .body(body)
              .retrieve()
              .toEntity(type));
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().value() == HttpStatus.BAD_REQUEST.value()) {
        throw new DocumentRefusedException(problem(e, "detail"));
      }
      throw unavailable(e);
    } catch (RestClientException e) {
      throw unavailable(e);
    }
  }

  private <T> Optional<T> found(Request request, Class<T> type) {
    try {
      return Optional.of(answered(request.build().retrieve().toEntity(type)).getBody());
    } catch (RestClientResponseException e) {
      // A 404 without the code comes from somewhere else, such as a wrong address.
      if (e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()
          && "not_found".equals(problem(e, "code"))) {
        return Optional.empty();
      }
      throw unavailable(e);
    } catch (RestClientException e) {
      throw unavailable(e);
    }
  }

  private static <T> ResponseEntity<T> answered(ResponseEntity<T> answer) {
    if (!answer.getStatusCode().is2xxSuccessful() || answer.getBody() == null) {
      throw new RestClientException("answered " + answer.getStatusCode() + " without a body");
    }
    return answer;
  }

  private static String problem(RestClientResponseException e, String field) {
    try {
      return String.valueOf(e.getResponseBodyAs(Map.class).get(field));
    } catch (RuntimeException notAProblem) {
      return "The document service refused the request.";
    }
  }

  private static ResponseStatusException unavailable(RestClientException e) {
    LOG.error("The document service failed: {}", e.getClass().getSimpleName());
    return new ResponseStatusException(
        HttpStatus.SERVICE_UNAVAILABLE, "The document service did not answer.", e);
  }

  /** A request that is ready to send. */
  private interface Request {
    RestClient.RequestHeadersSpec<?> build();
  }

  public record UploadLink(
      String pendingKey, String url, Map<String, String> headers, long expiresIn) {}

  public record DownloadUrl(String url, long expiresIn) {}

  /** What a template is filled with; {@code requestedBy} is the signed-in user. */
  public record NewDocument(
      String template,
      String language,
      Owner owner,
      String requestKey,
      String requestedBy,
      Map<String, Object> data) {

    /** A record's own text would hold the data. */
    @Override
    public String toString() {
      return "NewDocument[template=" + template + "]";
    }
  }

  /** A row of the backend's old table, under the names the service gives the fields. */
  public record OldRecord(
      String id,
      Owner owner,
      String category,
      String filename,
      String contentType,
      String s3Key,
      String uploaderUserId,
      String systemCategory,
      Instant createdAt) {}

  private record LinkRequest(String userId, String filename, String contentType, long size) {}

  private record StageRequest(
      String userId, String filename, String contentType, String category, String base64) {}

  private record Staged(String pendingKey) {}

  private record FileRequest(
      Owner owner, String pendingKey, String category, String filename, String contentType) {}

  private record StoreRequest(
      Owner owner, String category, String filename, String contentType, String base64) {}

  private record FiledId(String id) {}

  private record SearchRequest(List<Owner> owners) {}

  private record SearchResult(List<StoredDocument> documents) {}
}
