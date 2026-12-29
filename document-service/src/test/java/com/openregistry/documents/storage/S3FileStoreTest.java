package com.openregistry.documents.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** The links name the public address and are bound to one file; signing needs no storage. */
class S3FileStoreTest {

  private static final S3Properties PROPS =
      new S3Properties(
          "http://rustfs:9000",
          "https://files.example",
          "docs",
          "key",
          "secret",
          "us-east-1",
          1000,
          List.of());

  private final S3Client s3 = RecordingS3.create();
  private final S3FileStore store = new S3FileStore(s3, new S3Config().s3Presigner(PROPS), PROPS);

  @Test
  void anUploadLinkIsBoundToTypeAndSizeForFiveMinutes() {
    FileStore.Link link = store.uploadLink("pending/bart/1/id.pdf", "application/pdf", 42);
    assertThat(link.url())
        .startsWith("https://files.example/docs/pending/bart/1/id.pdf?")
        .contains("X-Amz-Expires=300", "X-Amz-SignedHeaders=content-length%3Bcontent-type%3Bhost");
    assertThat(link.headers()).containsEntry("Content-Type", "application/pdf");
  }

  @Test
  void aDownloadLinkLastsAMinuteAndSavesUnderASafeName() {
    FileStore.Link link = store.downloadLink("process/c/1/x.pdf", "a\"b/c.pdf");
    assertThat(link.url())
        .startsWith("https://files.example/docs/process/c/1/x.pdf?")
        .contains("X-Amz-Expires=60", "a_b_c.pdf");
  }

  @Test
  void aMissingSourceIsToldApartFromAFailure() {
    doThrow(failure(404, "NoSuchKey"), failure(500, "InternalError"), failure(404, "NoSuchBucket"))
        .when(s3)
        .copyObject(any(CopyObjectRequest.class));
    assertThat(store.copy("a", "b")).isFalse();
    assertThatThrownBy(() -> store.copy("a", "b")).isInstanceOf(S3Exception.class);
    assertThatThrownBy(() -> store.copy("a", "b")).isInstanceOf(S3Exception.class);
  }

  @Test
  void aCopyGoesFromTheFirstKeyToTheSecond() {
    assertThat(store.copy("from", "to")).isTrue();
    verify(s3)
        .copyObject(
            CopyObjectRequest.builder()
                .sourceBucket("docs")
                .sourceKey("from")
                .destinationBucket("docs")
                .destinationKey("to")
                .build());
  }

  @Test
  void aFileIsStoredWithItsTypeAndContentAndDeletedByItsKey() throws Exception {
    store.put("k", "application/pdf", new byte[] {1, 2});
    ArgumentCaptor<RequestBody> body = ArgumentCaptor.captor();
    verify(s3)
        .putObject(
            eq(
                PutObjectRequest.builder()
                    .bucket("docs")
                    .key("k")
                    .contentType("application/pdf")
                    .contentLength(2L)
                    .build()),
            body.capture());
    assertThat(body.getValue().contentStreamProvider().newStream().readAllBytes())
        .containsExactly(1, 2);

    store.delete("k");
    verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("docs").key("k").build());
  }

  private static S3Exception failure(int status, String code) {
    return (S3Exception)
        S3Exception.builder()
            .statusCode(status)
            .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
            .build();
  }
}
