package com.openregistry.documents.records;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.DocumentsController.SearchResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Reading records, searching by owner and download links. */
class DocumentsTest extends ApiTest {

  DocumentsTest(RestTestClient client, DocumentRepository documents, MemoryFileStore files) {
    super(client, documents, files);
  }

  @Test
  void aRecordIsReadWithoutItsStorageKey() {
    Document document = documents.save(invoice("c-1"));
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
    Document document = documents.save(invoice("c-1"));
    post(BACKEND, "/v1/documents/" + document.getId() + "/download-link", Map.of())
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.url")
        .isEqualTo("https://files.test/" + document.getS3Key())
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
    documents.save(invoice("c-1"));
    documents.save(invoice("c-999"));
    documents.save(invoice("other"));
    documents.save(
        Document.system(
            new Owner(OwnerType.COMPANY, "c-2"),
            "generated-approval-pdf",
            "a.pdf",
            "application/pdf",
            Caller.ENGINE));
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

  private static Document invoice(String caseId) {
    return Document.system(
        new Owner(OwnerType.CASE, caseId),
        "generated-approval-pdf",
        "a.pdf",
        "application/pdf",
        Caller.ENGINE);
  }
}
