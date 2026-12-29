package com.openregistry.documents.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The shape of storage keys (docs/security.md rule 6). */
class StorageKeysTest {

  @Test
  void aStagedKeyNamesItsUploader() {
    assertThat(StorageKeys.uploaderOf(StorageKeys.pending("bart", "my id.pdf"))).contains("bart");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "pending/bart/../homer/x",
        "pending/bart/../x",
        "pending/../bart/x",
        "pending//1/x",
        "pending/bart/1/",
        "pending/bart/1",
        "pending/bart/1/a/b",
        "/pending/bart/1/x",
        "process/bart/1/x",
        "pending/bart/1/x\n",
        ""
      })
  void anyOtherShapeIsNobodys(String key) {
    assertThat(StorageKeys.uploaderOf(key)).isEmpty();
  }

  @Test
  void aFileNameCannotLeaveItsPlace() {
    assertThat(StorageKeys.safeFilename("../../a \"b\".pdf")).isEqualTo(".._.._a__b_.pdf");
    assertThat(StorageKeys.safeFilename("..")).isEqualTo("file");
    assertThat(StorageKeys.safeFilename(null)).isEqualTo("file");
  }
}
