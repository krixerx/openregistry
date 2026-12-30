package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Whose upload a pending key names (docs/security.md rule 6). */
class PendingKeysTest {

  @Test
  void aKeyBelongsToTheUserItNames() {
    assertThat(PendingKeys.isOf("pending/bart/u-1/id.png", "bart")).isTrue();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "pending/homer/u-1/id.png",
        "pending/bart2/u-1/id.png",
        "pending/bart/../homer/id.png",
        "pending/bart/../homer",
        "pending/bart/u-1/..",
        "pending/bart//id.png",
        "pending/bart/u-1/",
        "pending/bart/id.png",
        "pending/bart/u-1/more/id.png",
        "/pending/bart/u-1/id.png",
        "process/bart/u-1/id.png",
      })
  void anyOtherKeyIsRefused(String key) {
    assertThat(PendingKeys.isOf(key, "bart")).isFalse();
  }

  @Test
  void noUserOwnsNoKey() {
    assertThat(PendingKeys.isOf("pending//u-1/id.png", "")).isFalse();
    assertThat(PendingKeys.isOf("pending/null/u-1/id.png", null)).isFalse();
  }
}
