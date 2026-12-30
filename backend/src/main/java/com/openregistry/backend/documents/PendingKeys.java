package com.openregistry.backend.documents;

import java.util.Arrays;

/** Whose staged upload a storage key names (docs/security.md rule 6). */
public final class PendingKeys {

  private PendingKeys() {}

  /**
   * True only for {@code pending/<user>/<uuid>/<file>}. Refuses {@code ..} and empty segments, so
   * {@code pending/bart/../homer/x} does not pass as bart's.
   */
  public static boolean isOf(String key, String user) {
    if (key == null || user == null || user.isBlank()) {
      return false;
    }
    String[] parts = key.split("/", -1);
    return parts.length == 4
        && "pending".equals(parts[0])
        && user.equals(parts[1])
        && Arrays.stream(parts).noneMatch(p -> p.isEmpty() || p.equals(".") || p.equals(".."));
  }
}
