package com.openregistry.backend.notifications;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** One notification as its reader gets it; the texts belong to the client, chosen by the kind. */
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

  /** Used by the query, which reads the time instead of a flag. */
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
