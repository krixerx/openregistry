package com.openregistry.backend.documents;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A stored document of a case; its bytes are in RustFS under {@link #s3Key}. */
@Entity
@Table(
    name = "documents",
    indexes = {@Index(name = "idx_documents_pi", columnList = "processInstanceId")})
public class Document {

  @Id private String id;

  @Column(nullable = false)
  private String processInstanceId;

  @Column(nullable = false)
  private String category;

  @Column(nullable = false)
  private String filename;

  @Column(nullable = false)
  private String contentType;

  @Column(nullable = false, length = 1024)
  private String s3Key;

  /** Null for a document the engine made. */
  private String uploaderUserId;

  /**
   * The category again for a document the engine made, else null. Unique per case, so a retried
   * step files one document.
   */
  private String systemCategory;

  @Column(nullable = false)
  private Instant createdAt;

  protected Document() {}

  public Document(
      String processInstanceId,
      String category,
      String filename,
      String contentType,
      String s3Key,
      String uploaderUserId) {
    this.id = UUID.randomUUID().toString();
    this.processInstanceId = processInstanceId;
    this.category = category;
    this.filename = filename;
    this.contentType = contentType;
    this.s3Key = s3Key;
    this.uploaderUserId = uploaderUserId;
    this.systemCategory = uploaderUserId == null ? category : null;
    this.createdAt = Instant.now();
  }

  public String getId() {
    return id;
  }

  public String getProcessInstanceId() {
    return processInstanceId;
  }

  public String getCategory() {
    return category;
  }

  public String getFilename() {
    return filename;
  }

  public String getContentType() {
    return contentType;
  }

  public String getS3Key() {
    return s3Key;
  }

  public String getUploaderUserId() {
    return uploaderUserId;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
