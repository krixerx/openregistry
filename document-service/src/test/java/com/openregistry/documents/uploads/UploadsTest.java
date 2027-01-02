package com.openregistry.documents.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.documents.ApiTest;
import com.openregistry.documents.MemoryFileStore;
import com.openregistry.documents.config.Caller;
import com.openregistry.documents.records.Document;
import com.openregistry.documents.records.DocumentRepository;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Staging and filing of uploads. */
class UploadsTest extends ApiTest {

  private static final String STAGED = "pending/bart/7/id.pdf";
  private static final String PERSON = "0b8f4a52-7d0e-4a57-9a53-0d5f6c1f2e3a";

  UploadsTest(
      RestTestClient restTestClient,
      DocumentRepository documentRepository,
      MemoryFileStore memoryFileStore) {
    super(restTestClient, documentRepository, memoryFileStore);
  }

  @Test
  void aLinkLeadsToTheUsersOwnStagingPlace() {
    post(BACKEND, "/v1/uploads/link", link("bart", 1000))
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.pendingKey")
        .value(String.class, key -> assertThat(key).matches("pending/bart/[0-9a-f-]{36}/id.pdf"))
        .jsonPath("$.url")
        .value(String.class, url -> assertThat(url).endsWith("/id.pdf?application/pdf,1000"))
        .jsonPath("$.expiresIn")
        .isEqualTo(300);
  }

  @ParameterizedTest
  @ValueSource(longs = {0, -1, 1001})
  void aSizeOutsideTheLimitGetsNoLink(long size) {
    refused(post(BACKEND, "/v1/uploads/link", link("bart", size)), "size must be");
  }

  @ParameterizedTest
  @ValueSource(strings = {"..", ".", "bart/../homer", "", " "})
  void aUsernameThatIsNoSegmentGetsNoLink(String user) {
    refused(post(BACKEND, "/v1/uploads/link", link(user, 10)), "userId");
  }

  @Test
  void htmlGetsNoLink() {
    Map<String, Object> request = new HashMap<>(link("bart", 10));
    request.put("contentType", "text/html");
    refused(post(BACKEND, "/v1/uploads/link", request), "contentType must be");
  }

  @Test
  void aSmallFileCanBeStagedInTheRequest() {
    post(BACKEND, "/v1/uploads/stage", stage("applicant-id-document", new byte[1000]))
        .expectStatus()
        .isOk();
    assertThat(memoryFileStore.keys()).singleElement().asString().startsWith("pending/bart/");
  }

  @Test
  void stagingRefusesASystemCategoryATooLargeFileAndBrokenBase64() {
    refused(
        post(BACKEND, "/v1/uploads/stage", stage("generated-certificate", new byte[1])),
        "category must be");
    refused(
        post(BACKEND, "/v1/uploads/stage", stage("applicant-id-document", new byte[1001])),
        "size must be");
    Map<String, Object> broken = new HashMap<>(stage("applicant-id-document", new byte[1]));
    broken.put("base64", "%%%");
    refused(post(BACKEND, "/v1/uploads/stage", broken), "base64");
    assertThat(memoryFileStore.keys()).isEmpty();
  }

  @Test
  void aStorageOutageIsA503WithoutItsReason() {
    memoryFileStore.goDown();
    post(BACKEND, "/v1/uploads/stage", stage("applicant-id-document", new byte[1]))
        .expectStatus()
        .isEqualTo(503)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("storage_unavailable")
        .jsonPath("$.detail")
        .isEqualTo("Storage did not answer.");
  }

  @ParameterizedTest
  @CsvSource({
    "case, c-1, process/c-1/",
    "person, " + PERSON + ", person/" + PERSON + "/",
    "company, 12345678, company/12345678/"
  })
  void aStagedFileIsFiledUnderItsOwner(String type, String id, String prefix) {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    post(ENGINE, "/v1/uploads/file", file(type, id)).expectStatus().isCreated();
    assertThat(memoryFileStore.keys())
        .singleElement()
        .asString()
        .startsWith(prefix)
        .endsWith("/id.pdf");
    assertThat(memoryFileStore.content(memoryFileStore.keys().iterator().next()))
        .containsExactly(1);
    Document filed = documentRepository.findAll().getFirst();
    assertThat(filed.getUploaderUserId()).isEqualTo("bart");
    assertThat(filed.getCreatedBy()).isEqualTo(Caller.ENGINE);
  }

  @Test
  void aRepeatAfterALostAnswerFindsTheSameDocument() {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    String first = id(post(ENGINE, "/v1/uploads/file", file("case", "c-1")));
    String second = id(post(ENGINE, "/v1/uploads/file", file("case", "c-1")).expectStatus().isOk());
    assertThat(second).isEqualTo(first);
    assertThat(documentRepository.count()).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"38001085718", "bart", "0B8F4A52-7D0E-4A57-9A53-0D5F6C1F2E3A"})
  void aPersonIsNamedOnlyByTheRegistrysId(String id) {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    refused(post(ENGINE, "/v1/uploads/file", file("person", id)), "owner.id");
    assertThat(documentRepository.count()).isZero();
  }

  @Test
  void aFiledDocumentIsAnsweredAlsoWhenTheStagedFileCannotBeDeleted() {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    memoryFileStore.failDeletes();
    String first =
        id(post(ENGINE, "/v1/uploads/file", file("case", "c-1")).expectStatus().isCreated());
    String second = id(post(ENGINE, "/v1/uploads/file", file("case", "c-1")).expectStatus().isOk());
    assertThat(second).isEqualTo(first);
  }

  @Test
  void aFileNameWithAControlCharacterIsRefusedBeforeAnythingIsCopied() {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    Map<String, Object> request = new HashMap<>(file("case", "c-1"));
    request.put("filename", "a\u0000.pdf");
    refused(post(ENGINE, "/v1/uploads/file", request), "filename");
    assertThat(memoryFileStore.keys()).containsExactly(STAGED);
  }

  @Test
  void aSystemCategoryIsRefusedForAnUpload() {
    memoryFileStore.put(STAGED, "application/pdf", new byte[] {1});
    Map<String, Object> request = new HashMap<>(file("case", "c-1"));
    request.put("category", "generated-certificate");
    refused(post(ENGINE, "/v1/uploads/file", request), "category must be");
    assertThat(memoryFileStore.keys()).containsExactly(STAGED);
  }

  @ParameterizedTest
  @ValueSource(strings = {"process/c-2/1/id.pdf", "pending/bart/../homer/id.pdf"})
  void aKeyThatIsNotAStagedFileIsRefused(String key) {
    memoryFileStore.put(key, "application/pdf", new byte[] {1});
    Map<String, Object> request = new HashMap<>(file("case", "c-1"));
    request.put("pendingKey", key);
    refused(post(ENGINE, "/v1/uploads/file", request), "pendingKey");
    assertThat(documentRepository.count()).isZero();
  }

  @Test
  void aFileThatWasNeverUploadedIsRefused() {
    refused(post(ENGINE, "/v1/uploads/file", file("case", "c-1")), "No such staged upload");
  }

  private static void refused(RestTestClient.ResponseSpec response, String detail) {
    response
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.detail")
        .value(String.class, text -> assertThat(text).contains(detail));
  }

  private static Map<String, Object> link(String user, long size) {
    return Map.of(
        "userId", user, "filename", "id.pdf", "contentType", "application/pdf", "size", size);
  }

  private static Map<String, Object> stage(String category, byte[] content) {
    return Map.of(
        "userId", "bart",
        "filename", "id.pdf",
        "contentType", "application/pdf",
        "category", category,
        "base64", Base64.getEncoder().encodeToString(content));
  }

  private static Map<String, Object> file(String type, String id) {
    return Map.of(
        "owner", owner(type, id),
        "pendingKey", STAGED,
        "category", "applicant-id-document",
        "filename", "id.pdf",
        "contentType", "application/pdf");
  }
}
