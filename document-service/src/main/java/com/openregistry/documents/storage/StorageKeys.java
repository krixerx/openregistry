package com.openregistry.documents.storage;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The storage keys, always {@code <root>/<owner>/<uuid>/<file>}. A key from outside passes only in
 * that shape, so {@code pending/bart/../homer/x} is nobody's.
 */
public final class StorageKeys {

  private static final String PENDING = "pending";

  private StorageKeys() {}

  public static String pending(String userId, String filename) {
    return key(PENDING, userId, UUID.randomUUID().toString(), filename);
  }

  public static String key(String root, String owner, String uuid, String filename) {
    return String.join("/", root, owner, uuid, safeFilename(filename));
  }

  /** The user a staged file belongs to; empty when the key is not that of a staged file. */
  public static Optional<String> uploaderOf(String pendingKey) {
    return segments(pendingKey).filter(s -> PENDING.equals(s.getFirst())).map(s -> s.get(1));
  }

  /** The third segment of a well-formed key. */
  public static Optional<String> uuidOf(String key) {
    return segments(key).map(s -> s.get(2));
  }

  /** The same for every repeat of a request, because it depends on the staged key only. */
  public static String uuidFor(String pendingKey) {
    return UUID.nameUUIDFromBytes(pendingKey.getBytes(StandardCharsets.UTF_8)).toString();
  }

  public static boolean isSegment(String value) {
    return value != null
        && !value.isBlank()
        && !value.equals(".")
        && !value.equals("..")
        && value.chars().noneMatch(c -> c == '/' || Character.isISOControl(c));
  }

  public static String safeFilename(String raw) {
    if (raw == null) {
      return "file";
    }
    String safe = raw.replaceAll("[^A-Za-z0-9._-]", "_");
    return safe.isBlank() || safe.matches("\\.+") ? "file" : safe;
  }

  private static Optional<List<String>> segments(String key) {
    if (key == null) {
      return Optional.empty();
    }
    List<String> parts = List.of(key.split("/", -1));
    return parts.size() == 4 && parts.stream().allMatch(StorageKeys::isSegment)
        ? Optional.of(parts)
        : Optional.empty();
  }
}
