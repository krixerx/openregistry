package com.openregistry.documents.records;

import com.openregistry.documents.config.Caller;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** The record of one stored document. It never changes after it is filed. */
@Entity
@Table(name = "documents")
public class Document implements Persistable<String> {

  @Id private String id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private OwnerType ownerType;

  @Column(nullable = false)
  private String ownerId;

  @Column(nullable = false, length = 63)
  private String category;

  @Column(nullable = false)
  private String filename;

  @Column(nullable = false)
  private String contentType;

  @Column(nullable = false, length = 1024)
  private String s3Key;

  private String uploaderUserId;

  /** Null for a file that was not made from a template. */
  @Column(length = 63)
  private String template;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Caller createdBy;

  /** The user the backend asked for, when there is one. */
  private String requestedBy;

  /** Unique for an owner, so a repeated request finds the first document. */
  @Column(nullable = false)
  private String requestKey;

  @Column(nullable = false)
  private Instant createdAt;

  /** Without it Spring Data would merge, and so overwrite, a record whose id exists. */
  @Transient private boolean fresh = true;

  protected Document() {}

  private Document(
      String id,
      Owner owner,
      String requestKey,
      String category,
      FileInfo file,
      String uploaderUserId,
      Caller createdBy,
      Instant createdAt) {
    this.id = id;
    this.ownerType = owner.type();
    this.ownerId = owner.id();
    this.requestKey = requestKey;
    this.category = category;
    this.filename = file.filename();
    this.contentType = file.contentType();
    this.s3Key = file.storageKey();
    this.uploaderUserId = uploaderUserId;
    this.createdBy = createdBy;
    this.createdAt = createdAt;
  }

  /** What a user uploaded, stored under a key made from {@code requestKey}. */
  public static Document upload(
      Owner owner,
      String requestKey,
      String category,
      String filename,
      String contentType,
      String uploader,
      Caller caller) {
    FileInfo file = new FileInfo(filename, contentType, owner.storageKey(requestKey, filename));
    return create(owner, requestKey, category, file, uploader, caller);
  }

  /** What the system made; an owner has one of each category. */
  public static Document system(
      Owner owner, String category, String filename, String contentType, Caller caller) {
    String uuid = UUID.randomUUID().toString();
    FileInfo file = new FileInfo(filename, contentType, owner.storageKey(uuid, filename));
    return create(owner, category, category, file, null, caller);
  }

  /** A PDF made from a template. {@code requestedBy} is the user the caller names, or null. */
  public static Document generated(
      Owner owner,
      String requestKey,
      String category,
      String filename,
      String template,
      String requestedBy,
      Caller caller) {
    String uuid = UUID.randomUUID().toString();
    FileInfo file = new FileInfo(filename, "application/pdf", owner.storageKey(uuid, filename));
    Document document = create(owner, requestKey, category, file, null, caller);
    document.template = template;
    document.requestedBy = requestedBy;
    return document;
  }

  /** A record from before this service, with its id, date and file. */
  public static Document imported(
      String id,
      Owner owner,
      String requestKey,
      String category,
      FileInfo file,
      String uploader,
      Instant createdAt) {
    return new Document(id, owner, requestKey, category, file, uploader, Caller.ENGINE, createdAt);
  }

  private static Document create(
      Owner owner,
      String requestKey,
      String category,
      FileInfo file,
      String uploader,
      Caller caller) {
    String id = UUID.randomUUID().toString();
    return new Document(id, owner, requestKey, category, file, uploader, caller, Instant.now());
  }

  @PostLoad
  @PostPersist
  void stored() {
    this.fresh = false;
  }

  @Override
  public boolean isNew() {
    return fresh;
  }

  @Override
  public String getId() {
    return id;
  }

  public Owner getOwner() {
    return new Owner(ownerType, ownerId);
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

  public Caller getCreatedBy() {
    return createdBy;
  }

  public String getTemplate() {
    return template;
  }

  public String getRequestedBy() {
    return requestedBy;
  }

  public String getRequestKey() {
    return requestKey;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  /** The file behind a record. */
  public record FileInfo(String filename, String contentType, String storageKey) {}
}
