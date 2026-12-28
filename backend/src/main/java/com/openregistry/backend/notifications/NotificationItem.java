package com.openregistry.backend.notifications;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** A notification as its reader gets it; the client chooses the text by kind. */
public record NotificationItem(
    String id,
    @Schema(
            allowableValues = {
              Notifications.CERTIFICATE_ISSUED,
              Notifications.SENT_BACK,
              Notifications.PAYMENT_DUE,
              Notifications.CERTIFICATE_WITHDRAWN
            })
        String kind,
    String processInstanceId,
    @Schema(description = "The case's number, or null while it has none.") String caseNumber,
    String serviceKey,
    Instant createdAt,
    boolean read) {

  /** For the query, which gives the time it was read instead of a flag. */
  public NotificationItem(
      String id,
      String kind,
      String processInstanceId,
      String caseNumber,
      String serviceKey,
      Instant createdAt,
      Instant readAt) {
    this(id, kind, processInstanceId, caseNumber, serviceKey, createdAt, readAt != null);
  }
}
