package com.openregistry.backend.documents;

import java.util.Set;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Checks that a storage key belongs to the user or case that sends it, and has the shape the
 * backend makes (docs/security.md rule 6).
 */
final class DocumentStorage {

  static final Set<String> ALLOWED_CONTENT_TYPES =
      Set.of("application/pdf", "image/jpeg", "image/png");

  private DocumentStorage() {}

  /** {@code pending/<user>/<uuid>/<file>} */
  static boolean isPendingKeyOf(String key, String userId) {
    return hasOwnedShape(key, "pending", userId);
  }

  /** {@code process/<case>/<uuid>/<file>} */
  static boolean isProcessKeyOf(String key, String processInstanceId) {
    return hasOwnedShape(key, "process", processInstanceId);
  }

  /**
   * Refuses {@code ..} and empty segments, so {@code pending/bart/../homer/x} does not pass as
   * bart's.
   */
  private static boolean hasOwnedShape(String key, String root, String owner) {
    if (key == null || owner == null || owner.isBlank()) {
      return false;
    }
    String[] parts = key.split("/", -1);
    if (parts.length != 4 || !root.equals(parts[0]) || !owner.equals(parts[1])) {
      return false;
    }
    for (String part : parts) {
      if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
        return false;
      }
    }
    return true;
  }

  static boolean objectExists(S3Client s3, String bucket, String key) {
    try {
      return s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build()) != null;
    } catch (NoSuchKeyException e) {
      return false;
    } catch (S3Exception e) {
      if (e.statusCode() == 404) return false;
      throw e;
    }
  }

  static String safeFilename(String raw) {
    if (raw == null) return "file";
    String trimmed = raw.replaceAll("[^A-Za-z0-9._-]", "_");
    return trimmed.isBlank() || trimmed.matches("\\.+") ? "file" : trimmed;
  }
}
