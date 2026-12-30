package com.openregistry.backend.documents;

import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.documents.DocumentsController.AttachmentResponse;
import com.openregistry.backend.documents.DocumentsController.ErrorResponse;
import com.openregistry.backend.notifications.Notifications;
import com.openregistry.backend.security.CaseAccessService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The document endpoints of the engine, forwarded to the document service. A pending key comes from
 * a form, so it must belong to someone who worked on the case.
 */
@RestController
@RequestMapping("/api/internal/documents")
public class InternalDocumentsController {

  private static final String CERTIFICATE = "generated-certificate";

  private final DocumentServiceClient documents;
  private final CaseAccessService caseAccess;
  private final Notifications notifications;
  private final TransactionTemplate transactions;
  private final ApplicationEventPublisher publisher;

  public InternalDocumentsController(
      DocumentServiceClient documents,
      CaseAccessService caseAccess,
      Notifications notifications,
      TransactionTemplate transactions,
      ApplicationEventPublisher publisher) {
    this.documents = documents;
    this.caseAccess = caseAccess;
    this.notifications = notifications;
    this.transactions = transactions;
    this.publisher = publisher;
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
    if (!uploadedByParticipant(req.pendingKey(), req.processInstanceId())) {
      return badRequest(
          "pendingKey must live under the pending/ prefix of the case initiator, the civil servant"
              + " who started it for its owner, or a user who completed one of its tasks.");
    }
    String id =
        documents.fileUpload(
            req.processInstanceId(),
            req.pendingKey(),
            req.category(),
            req.filename(),
            req.contentType());
    return ResponseEntity.ok(new AttachmentResponse(id));
  }

  /**
   * The case owner, the civil servant who started the case, or a user who completed one of its
   * tasks.
   */
  private boolean uploadedByParticipant(String pendingKey, String processInstanceId) {
    String initiator = caseAccess.starterOf(processInstanceId);
    if (initiator == null) {
      return false;
    }
    return PendingKeys.isOf(pendingKey, initiator)
        || PendingKeys.isOf(pendingKey, caseAccess.assistedByOf(processInstanceId))
        || caseAccess.completedStepAssignees(processInstanceId).stream()
            .anyMatch(assignee -> PendingKeys.isOf(pendingKey, assignee));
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
    String id =
        documents.store(
            req.processInstanceId(),
            req.category(),
            req.filename(),
            req.contentType(),
            req.base64());
    transactions.executeWithoutResult(
        status -> {
          // Also on a repeat: the first answer may have been lost before this was done.
          if (CERTIFICATE.equals(req.category())) {
            notifications.add(req.processInstanceId(), Notifications.CERTIFICATE_ISSUED, id);
          }
          publisher.publishEvent(new CaseChanged(req.processInstanceId()));
        });
    return ResponseEntity.ok(new AttachmentResponse(id));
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
