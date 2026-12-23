package com.openregistry.backend.documents;

import static com.openregistry.backend.documents.DocumentStorage.isPendingKeyOf;
import static com.openregistry.backend.documents.DocumentStorage.objectExists;
import static com.openregistry.backend.documents.DocumentStorage.safeFilename;

import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.documents.DocumentsController.AttachmentResponse;
import com.openregistry.backend.documents.DocumentsController.ErrorResponse;
import com.openregistry.backend.notifications.Notifications;
import com.openregistry.backend.security.CaseAccessService;
import com.openregistry.backend.storage.S3Properties;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Document endpoints only the engine calls, directly, authenticated by {@code X-Internal-Token} on
 * {@code /api/internal/**} (see {@link com.openregistry.backend.security.SecurityConfig}).
 *
 * <p>{@code move-pending} still treats its input as untrusted: the pending key comes from a process
 * variable a form wrote, so it is only moved when it lies under the {@code pending/<user>/} prefix
 * of the case initiator or of a user who completed one of the case's tasks (a civil servant
 * attaching a document in a review step). Otherwise a user could name another user's staged upload
 * and have the engine adopt it into a case.
 */
@RestController
@RequestMapping("/api/internal/documents")
public class InternalDocumentsController {

  private final S3Client s3;
  private final S3Properties props;
  private final DocumentRepository documents;
  private final CaseAccessService caseAccess;
  private final DocumentCategories categories;
  private final Notifications notifications;
  private final TransactionTemplate transactions;
  private final ApplicationEventPublisher publisher;

  public InternalDocumentsController(
      S3Client s3,
      S3Properties props,
      DocumentRepository documents,
      CaseAccessService caseAccess,
      DocumentCategories categories,
      Notifications notifications,
      TransactionTemplate transactions,
      ApplicationEventPublisher publisher) {
    this.notifications = notifications;
    this.transactions = transactions;
    this.publisher = publisher;
    this.categories = categories;
    this.s3 = s3;
    this.props = props;
    this.documents = documents;
    this.caseAccess = caseAccess;
  }

  @PostMapping("/move-pending")
  public ResponseEntity<?> movePending(@RequestBody MovePendingRequest req) {
    if (req == null
        || req.pendingKey() == null
        || req.processInstanceId() == null
        || req.filename() == null
        || req.contentType() == null
        || req.category() == null) {
      return badRequest("pendingKey, processInstanceId, filename, contentType, category required.");
    }
    if (!categories.isApplicantUpload(req.category())) {
      return badRequest("move-pending files an applicant upload; category must be one.");
    }
    String uploader = pendingKeyOwner(req.pendingKey(), req.processInstanceId());
    if (uploader == null) {
      return badRequest(
          "pendingKey must live under the pending/ prefix of the case initiator, the civil servant"
              + " who started it for its owner, or a user who completed one of its tasks.");
    }
    // Named after the pending key, so a retried move finds the document its first attempt filed.
    String destKey =
        "process/"
            + req.processInstanceId()
            + "/"
            + UUID.nameUUIDFromBytes(req.pendingKey().getBytes(StandardCharsets.UTF_8))
            + "/"
            + safeFilename(req.filename());
    Optional<Document> moved =
        documents.findByProcessInstanceIdAndS3Key(req.processInstanceId(), destKey);
    if (moved.isPresent()) {
      deletePending(req.pendingKey());
      return ResponseEntity.ok(new AttachmentResponse(moved.get().getId()));
    }
    if (!objectExists(s3, props.getBucket(), req.pendingKey())) {
      return badRequest("Pending object not found — already migrated or never uploaded?");
    }

    s3.copyObject(
        CopyObjectRequest.builder()
            .sourceBucket(props.getBucket())
            .sourceKey(req.pendingKey())
            .destinationBucket(props.getBucket())
            .destinationKey(destKey)
            .build());
    Document doc =
        documents.save(
            new Document(
                req.processInstanceId(),
                req.category(),
                req.filename(),
                req.contentType(),
                destKey,
                uploader));
    deletePending(req.pendingKey());
    return ResponseEntity.ok(new AttachmentResponse(doc.getId()));
  }

  private void deletePending(String pendingKey) {
    s3.deleteObject(
        DeleteObjectRequest.builder().bucket(props.getBucket()).key(pendingKey).build());
  }

  /**
   * Whose staged upload this is, if it may be filed on the case: the case initiator's, that of the
   * civil servant who started an assisted case, or that of a user who completed one of the case's
   * tasks (a reviewer, or a civil servant filling an owner's form); all from the case history
   * record. The operator is known from the start, so their upload never waits for the completed
   * step to reach the record. Null for any other prefix, an unknown case, or a malformed key.
   */
  private String pendingKeyOwner(String pendingKey, String processInstanceId) {
    String initiator = caseAccess.starterOf(processInstanceId);
    if (initiator == null) {
      return null;
    }
    if (isPendingKeyOf(pendingKey, initiator)) {
      return initiator;
    }
    String operator = caseAccess.assistedByOf(processInstanceId);
    if (operator != null && isPendingKeyOf(pendingKey, operator)) {
      return operator;
    }
    for (String assignee : caseAccess.completedStepAssignees(processInstanceId)) {
      if (isPendingKeyOf(pendingKey, assignee)) {
        return assignee;
      }
    }
    return null;
  }

  @PostMapping("/server-upload")
  public ResponseEntity<?> serverUpload(@RequestBody ServerUploadRequest req) {
    if (req == null
        || req.processInstanceId() == null
        || req.filename() == null
        || req.contentType() == null
        || req.category() == null
        || req.base64() == null) {
      return badRequest("processInstanceId, filename, contentType, category, base64 required.");
    }
    if (!categories.isSystem(req.category())) {
      return badRequest("server-upload files a system document; category must be one.");
    }

    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(req.base64());
    } catch (IllegalArgumentException e) {
      return badRequest("base64 was not decodable.");
    }
    // Same cap as /stage: the caller is the trusted engine, but a runaway
    // FreeMarker payload must not buffer unbounded bytes in memory.
    if (bytes.length == 0 || bytes.length > props.getMaxBytes()) {
      return badRequest("decoded size must be between 1 and " + props.getMaxBytes() + " bytes.");
    }
    Optional<Document> filed =
        documents.findByProcessInstanceIdAndSystemCategory(req.processInstanceId(), req.category());
    if (filed.isPresent()) {
      return alreadyFiled(filed.get());
    }

    String key =
        "process/"
            + req.processInstanceId()
            + "/"
            + UUID.randomUUID()
            + "/"
            + safeFilename(req.filename());

    s3.putObject(
        PutObjectRequest.builder()
            .bucket(props.getBucket())
            .key(key)
            .contentType(req.contentType())
            .contentLength((long) bytes.length)
            .build(),
        software.amazon.awssdk.core.sync.RequestBody.fromBytes(bytes));

    try {
      String id =
          transactions.execute(
              status -> {
                Document doc =
                    documents.saveAndFlush(
                        new Document(
                            req.processInstanceId(),
                            req.category(),
                            req.filename(),
                            req.contentType(),
                            key,
                            null));
                notifyOfCertificate(doc);
                publisher.publishEvent(new CaseChanged(doc.getProcessInstanceId()));
                return doc.getId();
              });
      return ResponseEntity.ok(new AttachmentResponse(id));
    } catch (DataIntegrityViolationException e) {
      // A parallel retry filed it first: keep its document, drop this copy. The violated
      // constraint ended the transaction, so what follows must stay outside it.
      s3.deleteObject(DeleteObjectRequest.builder().bucket(props.getBucket()).key(key).build());
      return documents
          .findByProcessInstanceIdAndSystemCategory(req.processInstanceId(), req.category())
          .<ResponseEntity<?>>map(this::alreadyFiled)
          .orElseThrow(() -> e);
    }
  }

  /** A repeated call also fills in a notification the first one left missing. */
  private ResponseEntity<?> alreadyFiled(Document doc) {
    transactions.executeWithoutResult(
        status -> {
          if (notifyOfCertificate(doc)) {
            publisher.publishEvent(new CaseChanged(doc.getProcessInstanceId()));
          }
        });
    return ResponseEntity.ok(new AttachmentResponse(doc.getId()));
  }

  private boolean notifyOfCertificate(Document doc) {
    return DocumentCategories.CERTIFICATE.equals(doc.getCategory())
        && notifications.add(
            doc.getProcessInstanceId(), Notifications.CERTIFICATE_ISSUED, doc.getId());
  }

  private static ResponseEntity<?> badRequest(String message) {
    return ResponseEntity.badRequest().body(new ErrorResponse("bad_request", message));
  }

  public record MovePendingRequest(
      String pendingKey,
      String processInstanceId,
      String filename,
      String contentType,
      String category) {}

  public record ServerUploadRequest(
      String processInstanceId,
      String filename,
      String contentType,
      String category,
      String base64) {}
}
