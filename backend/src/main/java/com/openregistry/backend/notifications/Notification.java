package com.openregistry.backend.notifications;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One event the applicant of a case is told about. It names the case, never the reader: whoever is
 * the case's applicant now sees it. Written only by {@link NotificationRepository#insert}.
 */
@Entity
@Table(name = "notifications")
public class Notification {

  @Id
  @Column(length = 36)
  private String id;

  @Column(nullable = false)
  private String processInstanceId;

  @Column(nullable = false, length = 32)
  private String kind;

  @Column(nullable = false)
  private String sourceId;

  @Column(nullable = false)
  private Instant createdAt;

  private Instant readAt;

  protected Notification() {
    // JPA
  }
}
