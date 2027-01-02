package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.backend.documents.StoredDocument.Owner;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** What the backend sends to the document service, and that a missing document is no failure. */
class DocumentServiceClientTest {

  private static final String TOKEN = "backend-token-for-tests";

  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final List<String> bodies = new CopyOnWriteArrayList<>();
  private final List<String> authorizations = new CopyOnWriteArrayList<>();
  private final ObjectMapper objectMapper = new ObjectMapper();
  private volatile int status = 200;
  private volatile String answer = "{}";
  private volatile String location;
  private HttpServer server;
  private DocumentServiceClient documentServiceClient;

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        ex -> {
          requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getRawPath());
          authorizations.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
          bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          if (location != null) {
            ex.getResponseHeaders().add("Location", location);
          }
          ex.getResponseHeaders().add("Content-Type", "application/json");
          byte[] body = answer.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.start();
    documentServiceClient =
        new DocumentServiceClient("http://127.0.0.1:" + server.getAddress().getPort(), TOKEN);
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  private static void assertUnavailable(ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void aDocumentIsReadWithTheBackendToken() {
    answer =
        """
        {"id":"d-1","owner":{"type":"case","id":"pi-1"},"category":"c","filename":"f.pdf",
         "contentType":"application/pdf","uploaderUserId":null,"createdAt":"2026-11-01T08:00:00Z"}
        """;

    StoredDocument found = documentServiceClient.find("d-1").orElseThrow();

    assertThat(found.caseId()).isEqualTo("pi-1");
    assertThat(found.createdAt()).isEqualTo(Instant.parse("2026-11-01T08:00:00Z"));
    assertThat(requests).containsExactly("GET /v1/documents/d-1");
    assertThat(authorizations).containsExactly("Bearer " + TOKEN);
  }

  @Test
  void aDocumentOfAPersonHasNoCase() {
    answer = "{\"id\":\"d-1\",\"owner\":{\"type\":\"person\",\"id\":\"pi-1\"}}";
    assertThat(documentServiceClient.find("d-1").orElseThrow().caseId()).isNull();
  }

  @Test
  void aMissingDocumentIsEmpty() {
    status = 404;
    answer = "{\"code\":\"not_found\",\"detail\":\"No such document.\"}";
    assertThat(documentServiceClient.find("d-1")).isEmpty();
    assertThat(documentServiceClient.downloadLink("d-1")).isEmpty();
  }

  @Test
  void aNotFoundThatIsNotTheServicesOwnIsAFailure() {
    status = 404;
    answer = "<html>wrong address</html>";
    assertUnavailable(() -> documentServiceClient.find("d-1"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "../uploads/link", "a/b", "a?b", "a%2Fb", "a b"})
  void anIdThatIsNoIdIsNotSent(String id) {
    assertThat(documentServiceClient.find(id)).isEmpty();
    assertThat(documentServiceClient.downloadLink(id)).isEmpty();
    assertThat(requests).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 409, 500, 503})
  void anyOtherAnswerIsUnavailable(int code) {
    status = code;
    answer = "{\"code\":\"x\",\"detail\":\"internal detail\"}";
    assertUnavailable(() -> documentServiceClient.find("d-1"));
    assertUnavailable(() -> documentServiceClient.ofCases(List.of("pi-1")));
    assertUnavailable(
        () -> documentServiceClient.fileUpload("pi-1", "k", "c", "f.pdf", "application/pdf"));
  }

  @Test
  void aServiceThatIsDownIsUnavailable() {
    server.stop(0);
    assertUnavailable(() -> documentServiceClient.find("d-1"));
    assertUnavailable(
        () -> documentServiceClient.uploadLink("bart", "f.pdf", "application/pdf", 1));
  }

  @Test
  void aSuccessWithoutABodyIsUnavailable() {
    answer = "";
    assertUnavailable(() -> documentServiceClient.find("d-1"));
  }

  @Test
  void aRedirectIsNotFollowed() {
    status = 302;
    location = "/elsewhere";
    assertUnavailable(() -> documentServiceClient.find("d-1"));
    assertUnavailable(
        () -> documentServiceClient.stage("bart", "f.pdf", "application/pdf", "c", "AA=="));
    assertThat(requests).hasSize(2);
  }

  @Test
  void aRefusalKeepsTheServicesMessage() {
    status = 400;
    answer = "{\"code\":\"bad_request\",\"detail\":\"size must be between 1 and 10 bytes.\"}";
    assertThatThrownBy(
            () -> documentServiceClient.uploadLink("bart", "f.pdf", "application/pdf", 0))
        .isInstanceOf(DocumentRefusedException.class)
        .hasMessage("size must be between 1 and 10 bytes.");
  }

  @Test
  void manyCasesAreAskedInPartsTheServiceAccepts() {
    answer = "{\"documents\":[]}";
    documentServiceClient.ofCases(IntStream.range(0, 2001).mapToObj(i -> "pi-" + i).toList());

    assertThat(bodies)
        .extracting(b -> objectMapper.readTree(b).path("owners").size())
        .containsExactly(1000, 1000, 1);
  }

  /** The document service's GenerationTest answers the same request with such a record. */
  @Test
  void aDocumentForAPersonNamesTheUserAndNoCase() {
    status = 201;
    answer = "{\"id\":\"d-1\"}";
    String id =
        documentServiceClient.create(
            new DocumentServiceClient.NewDocument(
                "test-letter",
                null,
                Owner.ofPerson("7c9e6679-7425-40de-944b-e07fc1f90ae7"),
                null,
                "bart",
                Map.of("subject", "Hello")));

    assertThat(id).isEqualTo("d-1");
    assertThat(requests).containsExactly("POST /v1/documents");
    assertThat(objectMapper.readTree(bodies.getFirst()))
        .isEqualTo(
            objectMapper.readTree(
                """
                {"template":"test-letter","language":null,
                 "owner":{"type":"person","id":"7c9e6679-7425-40de-944b-e07fc1f90ae7"},
                 "requestKey":null,"requestedBy":"bart","data":{"subject":"Hello"}}
                """));

    status = 200;
    answer =
        """
        {"id":"d-1","owner":{"type":"person","id":"7c9e6679-7425-40de-944b-e07fc1f90ae7"},
         "category":"c","filename":"letter-Hello.pdf","requestedBy":"bart"}
        """;
    StoredDocument record = documentServiceClient.find("d-1").orElseThrow();
    assertThat(record.requestedBy()).isEqualTo("bart");
    assertThat(record.caseId()).isNull();
  }

  /** The service refuses unknown fields, so the names must be exactly these. */
  @Test
  void theBodiesHaveTheFieldsTheServiceKnows() {
    answer = "{\"id\":\"d-1\",\"pendingKey\":\"k\",\"expiresIn\":300}";
    documentServiceClient.uploadLink("bart", "f.pdf", "application/pdf", 1);
    documentServiceClient.stage("bart", "f.pdf", "application/pdf", "c", "AA==");
    documentServiceClient.fileUpload("pi-1", "k", "c", "f.pdf", "application/pdf");

    assertThat(requests)
        .containsExactly(
            "POST /v1/uploads/link", "POST /v1/uploads/stage", "POST /v1/uploads/file");
    assertThat(bodies)
        .extracting(
            b ->
                String.join(
                    " ", objectMapper.readTree(b).propertyNames().stream().sorted().toList()))
        .containsExactly(
            "contentType filename size userId",
            "base64 category contentType filename userId",
            "category contentType filename owner pendingKey");
    assertThat(objectMapper.readTree(bodies.get(2)).path("owner").propertyNames())
        .containsExactlyInAnyOrder("type", "id");
  }
}
