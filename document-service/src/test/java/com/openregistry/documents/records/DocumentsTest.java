package com.openregistry.documents.records;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.DocumentsController.SearchResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Reading records, searching by owner and download links. */
class DocumentsTest extends ApiTest {

  DocumentsTest(
      RestTestClient restTestClient,
      DocumentRepository documentRepository,
      MemoryFileStore memoryFileStore) {
    super(restTestClient, documentRepository, memoryFileStore);
  }

  @Test
  void aRecordIsReadWithoutItsStorageKey() {
    Document document = documentRepository.save(invoice("c-1"));
    Map<?, ?> body =
        get(BACKEND, "/v1/documents/" + document.getId())
            .expectStatus()
            .isOk()
            .expectBody(Map.class)
            .returnResult()
            .getResponseBody();
    assertThat(body.get("owner")).isEqualTo(Map.of("type", "case", "id", "c-1"));
    assertThat(body.toString()).doesNotContain(document.getS3Key(), "process/");
  }

  @Test
  void aDownloadLinkLastsAMinute() {
    Document document = documentRepository.save(invoice("c-1"));
    post(BACKEND, "/v1/documents/" + document.getId() + "/download-link", Map.of())
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.url")
        .isEqualTo("https://files.test/" + document.getS3Key() + "?a.pdf")
        .jsonPath("$.expiresIn")
        .isEqualTo(60);
  }

  @Test
  void anUnknownDocumentIsNotFound() {
    get(BACKEND, "/v1/documents/nope")
        .expectStatus()
        .isNotFound()
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("not_found");
    post(BACKEND, "/v1/documents/nope/download-link", Map.of()).expectStatus().isNotFound();
  }

  @Test
  void aSearchFindsOnlyTheNamedOwnersAlsoAThousandOfThem() {
    documentRepository.save(invoice("c-1"));
    documentRepository.save(invoice("c-999"));
    documentRepository.save(invoice("other"));
    documentRepository.save(invoice(new Owner(OwnerType.COMPANY, "c-2")));
    List<Map<String, Object>> owners =
        IntStream.range(0, 1000).mapToObj(i -> owner("case", "c-" + i)).toList();
    SearchResponse found =
        post(BACKEND, "/v1/documents/search", Map.of("owners", owners))
            .expectStatus()
            .isOk()
            .expectBody(SearchResponse.class)
            .returnResult()
            .getResponseBody();
    assertThat(found.documents()).extracting(d -> d.owner().id()).containsExactly("c-1", "c-999");
  }

  @Test
  void aSearchAnswersTheOldestFirst() {
    documentRepository.save(dated("a", "2026-12-03T00:00:00Z"));
    documentRepository.save(dated("b", "2026-12-01T00:00:00Z"));
    documentRepository.save(dated("c", "2026-12-02T00:00:00Z"));
    SearchResponse found =
        post(BACKEND, "/v1/documents/search", Map.of("owners", List.of(owner("case", "c-1"))))
            .expectBody(SearchResponse.class)
            .returnResult()
            .getResponseBody();
    assertThat(found.documents()).extracting(d -> d.id()).containsExactly("b", "c", "a");
  }

  @Test
  void aSearchNeedsOneToAThousandOwners() {
    List<Map<String, Object>> tooMany =
        IntStream.range(0, 1001).mapToObj(i -> owner("case", "c-" + i)).toList();
    for (List<?> owners : List.of(List.of(), tooMany)) {
      post(BACKEND, "/v1/documents/search", Map.of("owners", owners))
          .expectStatus()
          .isBadRequest()
          .expectBody()
          .jsonPath("$.detail")
          .isEqualTo("Missing or invalid: owners.");
    }
  }

  private static Document dated(String id, String createdAt) {
    Document document =
        Document.upload(
            new Owner(OwnerType.CASE, "c-1"),
            id,
            "applicant-id-document",
            "a.pdf",
            "application/pdf",
            "bart",
            Caller.ENGINE);
    ReflectionTestUtils.setField(document, "id", id);
    ReflectionTestUtils.setField(document, "createdAt", Instant.parse(createdAt));
    return document;
  }

  private static Document invoice(String caseId) {
    return invoice(new Owner(OwnerType.CASE, caseId));
  }

  private static Document invoice(Owner owner) {
    return Document.generated(
        owner,
        "generated-approval-pdf",
        "generated-approval-pdf",
        "a.pdf",
        "vehicle-fee-invoice",
        null,
        Caller.ENGINE);
  }
}
