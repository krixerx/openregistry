package com.openregistry.documents.legacy;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.DocumentRepository;
import com.openregistry.documents.storage.StorageKeys;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Old records and the PDFs of cases on old process versions. */
class LegacyTest extends ApiTest {

  private static final String CREATED = "2026-12-28T10:15:30.123456Z";
  private static final String PENDING = "pending/bart/7/id.pdf";
  private static final String MOVED = "process/c-1/" + StorageKeys.uuidFor(PENDING) + "/id.pdf";

  LegacyTest(RestTestClient client, DocumentRepository documents, MemoryFileStore files) {
    super(client, documents, files);
  }

  @Test
  void anImportKeepsIdDateUploaderAndFileAndARepeatChangesNothing() {
    post(BACKEND, "/v1/documents/import", upload("old-1", MOVED)).expectStatus().isCreated();
    Map<String, Object> changed = new HashMap<>(upload("old-1", MOVED));
    changed.put("filename", "other.pdf");
    post(BACKEND, "/v1/documents/import", changed).expectStatus().isOk();

    Document kept = documents.findAll().getFirst();
    assertThat(documents.count()).isEqualTo(1);
    assertThat(kept.getId()).isEqualTo("old-1");
    assertThat(kept.getCreatedAt()).isEqualTo(Instant.parse(CREATED));
    assertThat(kept.getUploaderUserId()).isEqualTo("bart");
    assertThat(kept.getS3Key()).isEqualTo(MOVED);
    assertThat(kept.getFilename()).isEqualTo("id.pdf");
  }

  @Test
  void twoOldRecordsOfOneFileAreBothTakenIn() {
    post(BACKEND, "/v1/documents/import", upload("old-1", MOVED)).expectStatus().isCreated();
    post(BACKEND, "/v1/documents/import", upload("old-2", MOVED)).expectStatus().isCreated();
    post(BACKEND, "/v1/documents/import", upload("old-2", MOVED)).expectStatus().isOk();
    assertThat(documents.findAll())
        .extracting(Document::getId)
        .containsExactlyInAnyOrder("old-1", "old-2");
  }

  @Test
  void aCertificateThatGotAnotherIdDuringARollbackIsTakenInToo() {
    post(BACKEND, "/v1/documents/store", certificate()).expectStatus().isCreated();
    Map<String, Object> old = new HashMap<>(upload("old-1", "process/c-1/9/cert.pdf"));
    old.remove("uploaderUserId");
    old.put("category", "generated-certificate");
    old.put("systemCategory", "generated-certificate");
    post(BACKEND, "/v1/documents/import", old).expectStatus().isCreated();
    assertThat(documents.count()).isEqualTo(2);
  }

  @Test
  void anOldRecordWithAnEmptyFileNameIsTakenIn() {
    Map<String, Object> old = new HashMap<>(upload("old-1", MOVED));
    old.put("filename", "");
    post(BACKEND, "/v1/documents/import", old).expectStatus().isCreated();
  }

  @Test
  void aRepeatedStepFindsAnUploadMovedBeforeTheSwitch() {
    post(BACKEND, "/v1/documents/import", upload("old-1", MOVED)).expectStatus().isCreated();
    String found =
        id(
            post(
                    ENGINE,
                    "/v1/uploads/file",
                    Map.of(
                        "owner", owner("case", "c-1"),
                        "pendingKey", PENDING,
                        "category", "applicant-id-document",
                        "filename", "id.pdf",
                        "contentType", "application/pdf"))
                .expectStatus()
                .isOk());
    assertThat(found).isEqualTo("old-1");
  }

  @Test
  void aCertificateIsStoredOnceAndLeavesNoSecondFile() {
    String first = id(post(BACKEND, "/v1/documents/store", certificate()));
    String second = id(post(BACKEND, "/v1/documents/store", certificate()).expectStatus().isOk());
    assertThat(second).isEqualTo(first);
    assertThat(files.keys()).hasSize(1);
  }

  @Test
  void anUploadCannotBeStoredAsASystemDocument() {
    Map<String, Object> request = new HashMap<>(certificate());
    request.put("category", "applicant-id-document");
    post(BACKEND, "/v1/documents/store", request)
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.detail")
        .isEqualTo("category must be one that only the system files.");
    assertThat(files.keys()).isEmpty();
  }

  private static Map<String, Object> certificate() {
    return Map.of(
        "owner", owner("case", "c-1"),
        "category", "generated-certificate",
        "filename", "cert.pdf",
        "contentType", "application/pdf",
        "base64", Base64.getEncoder().encodeToString(new byte[] {1, 2}));
  }

  private static Map<String, Object> upload(String id, String key) {
    return Map.of(
        "id",
        id,
        "owner",
        owner("case", "c-1"),
        "category",
        "applicant-id-document",
        "filename",
        "id.pdf",
        "contentType",
        "application/pdf",
        "s3Key",
        key,
        "uploaderUserId",
        "bart",
        "createdAt",
        CREATED);
  }
}
