package com.openregistry.documents.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.records.DocumentRepository;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Who may use which call (docs/security.md rule 5). */
class CallerAccessTest extends ApiTest {

  CallerAccessTest(RestTestClient client, DocumentRepository documents, MemoryFileStore files) {
    super(client, documents, files);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/v1/uploads/link",
        "/v1/uploads/stage",
        "/v1/uploads/file",
        "/v1/documents",
        "/v1/documents/search",
        "/v1/documents/import",
        "/v1/documents/store",
        "/v1/documents/x/download-link"
      })
  void noCallAnswersWithoutAKnownToken(String path) {
    client
        .post()
        .uri(path)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of())
        .exchange()
        .expectStatus()
        .isUnauthorized()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("unauthorized");
    post("some-other-token", path, Map.of())
        .expectStatus()
        .isUnauthorized()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void aTokenOutsideABearerHeaderIsNotAccepted() {
    client
        .get()
        .uri("/v1/documents/x")
        .header(HttpHeaders.AUTHORIZATION, BACKEND)
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/v1/uploads/link",
        "/v1/uploads/stage",
        "/v1/documents/search",
        "/v1/documents/import",
        "/v1/documents/store",
        "/v1/documents/x/download-link"
      })
  void theEngineGetsNoBackendOnlyCall(String path) {
    post(ENGINE, path, Map.of())
        .expectStatus()
        .isForbidden()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("forbidden");
  }

  @Test
  void theEngineCannotReadARecord() {
    get(ENGINE, "/v1/documents/x").expectStatus().isForbidden();
  }

  @Test
  void aCallerNamedInTheBodyIsRefusedAndNothingIsFiled() {
    files.put("pending/bart/1/id.pdf", "application/pdf", new byte[] {1});
    post(
            ENGINE,
            "/v1/uploads/file",
            Map.of(
                "owner", owner("case", "c-1"),
                "pendingKey", "pending/bart/1/id.pdf",
                "category", "applicant-id-document",
                "filename", "id.pdf",
                "contentType", "application/pdf",
                "createdBy", "BACKEND"))
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("bad_request");
    assertThat(documents.count()).isZero();
  }

  @Test
  void onlyHealthIsOpenAndItShowsNothingElse() {
    for (String path : new String[] {"", "/liveness", "/readiness"}) {
      Map<?, ?> body =
          client
              .get()
              .uri("/actuator/health" + path)
              .exchange()
              .expectStatus()
              .isOk()
              .expectBody(Map.class)
              .returnResult()
              .getResponseBody();
      assertThat(body.get("status")).isEqualTo("UP");
      assertThat(body.toString()).doesNotContain("H2", "components");
    }
    get(BACKEND, "/actuator/env").expectStatus().isForbidden();
  }

  @Test
  void anUnlistedPathIsRefusedAlsoToTheBackend() {
    get(BACKEND, "/other").expectStatus().isEqualTo(HttpStatus.FORBIDDEN);
  }
}
