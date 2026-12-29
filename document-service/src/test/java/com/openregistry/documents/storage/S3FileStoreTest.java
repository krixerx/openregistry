package com.openregistry.documents.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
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

  private final S3Client s3 = mock();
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
    when(s3.copyObject(any(Consumer.class)))
        .thenThrow(S3Exception.builder().statusCode(404).build())
        .thenThrow(S3Exception.builder().statusCode(500).build());
    assertThat(store.copy("a", "b")).isFalse();
    assertThatThrownBy(() -> store.copy("a", "b")).isInstanceOf(S3Exception.class);
  }
}
