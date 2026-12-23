package com.openregistry.backend.certificates;

import com.openregistry.backend.casehistory.CaseBusyException;
import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseLock;
import com.openregistry.backend.errors.ApiError;
import com.openregistry.backend.forms.RegistryClient;
import com.openregistry.backend.forms.RegistryException;
import com.openregistry.backend.notifications.Notifications;
import com.openregistry.backend.security.CaseAccessService;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * A case's certificate in the back office: a civil servant reads its register entry and withdraws
 * it for good. The register records the caller's username, never a value from the body.
 */
@RestController
@RequestMapping("/api/backoffice/cases/{processInstanceId}/certificate")
public class BackofficeCertificateController {

  static final ApiError UNAVAILABLE =
      new ApiError("registry_unavailable", "The certificate register cannot be reached right now.");

  private static final ApiError INVALID_REASON =
      new ApiError("invalid_reason", "The reason is 1 to 500 characters.");

  private static final Logger log = LoggerFactory.getLogger(BackofficeCertificateController.class);
  private static final Pattern ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9:._-]{0,63}$");
  private static final int MAX_REASON = 500;

  private final RegistryClient registry;
  private final CaseAccessService caseAccess;
  private final CaseLock lock;
  private final Notifications notifications;
  private final ApplicationEventPublisher publisher;

  public BackofficeCertificateController(
      RegistryClient registry,
      CaseAccessService caseAccess,
      CaseLock lock,
      Notifications notifications,
      ApplicationEventPublisher publisher) {
    this.registry = registry;
    this.caseAccess = caseAccess;
    this.lock = lock;
    this.notifications = notifications;
    this.publisher = publisher;
  }

  /** The register entry as staff see it; the last three are null while it is valid. */
  public record Certificate(
      String number,
      String subject,
      String issuedOn,
      String status,
      String withdrawnAt,
      String withdrawnBy,
      String withdrawnReason) {

    static Certificate of(JsonNode entry) {
      return new Certificate(
          text(entry, "number"),
          text(entry, "subject"),
          text(entry, "issuedOn"),
          text(entry, "status"),
          text(entry, "withdrawnAt"),
          text(entry, "withdrawnBy"),
          text(entry, "withdrawnReason"));
    }

    private static String text(JsonNode entry, String field) {
      return entry.path(field).asString(null);
    }
  }

  /** What a civil servant sends to withdraw a certificate. */
  public record Withdrawal(String reason) {}

  @GetMapping
  public ResponseEntity<?> certificate(@PathVariable String processInstanceId) {
    if (!accessible(processInstanceId)) {
      return notFound();
    }
    return registry
        .certificate(processInstanceId)
        .<ResponseEntity<?>>map(entry -> ResponseEntity.ok(Certificate.of(entry)))
        .orElseGet(BackofficeCertificateController::notFound);
  }

  @PostMapping("/withdrawal")
  public ResponseEntity<?> withdraw(
      @PathVariable String processInstanceId, @RequestBody Withdrawal withdrawal) {
    String me = caseAccess.callerUsername();
    if (me == null) {
      return refused(HttpStatus.FORBIDDEN, ApiError.forStatus(HttpStatus.FORBIDDEN));
    }
    if (!accessible(processInstanceId)) {
      return notFound();
    }
    if (caseAccess.isCaseStarter(processInstanceId)) {
      log.warn(
          "Refused {} to withdraw the certificate of case {}: they applied for the case themselves",
          me,
          processInstanceId);
      return refused(
          HttpStatus.FORBIDDEN,
          new ApiError(
              "own_case",
              "A certificate cannot be withdrawn by the person who applied for the case."));
    }
    String reason = withdrawal.reason() == null ? "" : withdrawal.reason().strip();
    if (reason.isEmpty()
        || reason.codePointCount(0, reason.length()) > MAX_REASON
        || reason.indexOf('\0') >= 0) {
      log.warn(
          "Refused {} to withdraw the certificate of case {}: invalid_reason",
          me,
          processInstanceId);
      return refused(HttpStatus.BAD_REQUEST, INVALID_REASON);
    }
    Certificate withdrawn =
        lock.hold(processInstanceId, () -> withdrawAndNotify(processInstanceId, me, reason));
    log.info("Certificate of case {} withdrawn by {}", processInstanceId, me);
    return ResponseEntity.ok(withdrawn);
  }

  /** The notification comes first, so a register that refuses takes it back with the rollback. */
  private Certificate withdrawAndNotify(String processInstanceId, String by, String reason) {
    notifications.add(
        processInstanceId, Notifications.CERTIFICATE_WITHDRAWN, Notifications.WITHDRAWAL);
    Certificate withdrawn =
        Certificate.of(registry.withdrawCertificate(processInstanceId, by, reason));
    publisher.publishEvent(new CaseChanged(processInstanceId));
    return withdrawn;
  }

  @ExceptionHandler(CaseBusyException.class)
  ResponseEntity<?> caseBusy() {
    log.warn("Refused a certificate withdrawal: too many cases are locked");
    return refused(
        HttpStatus.SERVICE_UNAVAILABLE,
        new ApiError("case_busy", "The service is busy. Try again in a moment."));
  }

  @ExceptionHandler(RegistryException.class)
  ResponseEntity<?> registryRefused(RegistryException e) {
    log.warn(
        "The register refused a certificate request of {}: {}",
        caseAccess.callerUsername(),
        e.kind());
    return switch (e.kind()) {
      case NOT_FOUND -> notFound();
      case WITHDRAWN ->
          refused(
              HttpStatus.CONFLICT,
              new ApiError("already_withdrawn", "The certificate was already withdrawn."));
      case INVALID -> refused(HttpStatus.BAD_REQUEST, INVALID_REASON);
      default -> refused(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
    };
  }

  private boolean accessible(String processInstanceId) {
    if (ID.matcher(processInstanceId).matches() && caseAccess.canAccessCase(processInstanceId)) {
      return true;
    }
    log.warn(
        "Refused the certificate of a case to {}: no access or no such case",
        caseAccess.callerUsername());
    return false;
  }

  private static ResponseEntity<?> notFound() {
    return refused(HttpStatus.NOT_FOUND, ApiError.forStatus(HttpStatus.NOT_FOUND));
  }

  private static ResponseEntity<?> refused(HttpStatus status, ApiError error) {
    return ResponseEntity.status(status).body(error);
  }
}
