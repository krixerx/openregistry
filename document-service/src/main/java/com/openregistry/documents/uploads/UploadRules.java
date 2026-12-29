package com.openregistry.documents.uploads;

import com.openregistry.documents.errors.Refusal;
import com.openregistry.documents.records.DocumentCategories;
import com.openregistry.documents.storage.S3Properties;
import java.util.Base64;
import java.util.Set;
import org.springframework.stereotype.Component;

/** What a file must satisfy before the service takes it. */
@Component
public class UploadRules {

  private static final Set<String> CONTENT_TYPES =
      Set.of("application/pdf", "image/jpeg", "image/png");

  private final DocumentCategories categories;
  private final long maxBytes;

  public UploadRules(DocumentCategories categories, S3Properties props) {
    this.categories = categories;
    this.maxBytes = props.maxBytes();
  }

  void requireContentType(String contentType) {
    if (!CONTENT_TYPES.contains(contentType)) {
      throw Refusal.badRequest("contentType must be PDF, JPEG or PNG.");
    }
  }

  void requireApplicantCategory(String category) {
    if (!categories.isApplicantUpload(category)) {
      throw Refusal.badRequest("category must be one that an applicant may upload.");
    }
  }

  public void requireSystemCategory(String category) {
    if (!categories.isSystem(category)) {
      throw Refusal.badRequest("category must be one that only the system files.");
    }
  }

  void requireSize(long size) {
    if (size <= 0 || size > maxBytes) {
      throw Refusal.badRequest("size must be between 1 and " + maxBytes + " bytes.");
    }
  }

  public byte[] decode(String base64) {
    byte[] content;
    try {
      content = Base64.getDecoder().decode(base64);
    } catch (IllegalArgumentException e) {
      throw Refusal.badRequest("base64 cannot be decoded.");
    }
    requireSize(content.length);
    return content;
  }
}
