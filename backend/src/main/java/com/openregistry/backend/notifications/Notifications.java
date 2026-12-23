package com.openregistry.backend.notifications;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the applicants are told about their cases: recorded beside the fact it reports, in the same
 * transaction, and read by whoever is the case's applicant.
 */
@Service
public class Notifications {

  public static final String CERTIFICATE_ISSUED = "certificate_issued";
  public static final String SENT_BACK = "sent_back";
  public static final String PAYMENT_DUE = "payment_due";
  public static final String CERTIFICATE_WITHDRAWN = "certificate_withdrawn";

  /** The source of a withdrawal: a certificate is withdrawn once, so it needs no id. */
  public static final String WITHDRAWAL = "withdrawal";

  static final Duration KEPT = Duration.ofDays(90);
  static final int MAX_PAGE_SIZE = 200;

  /** Far beyond any real list; a larger page would overflow the query's offset. */
  private static final int MAX_PAGE = 1_000_000;

  /** The kinds that ask the applicant to do something, over when their step ends. */
  private static final List<String> TO_DO = List.of(SENT_BACK, PAYMENT_DUE);

  private static final Logger log = LoggerFactory.getLogger(Notifications.class);

  private final NotificationRepository notifications;

  Notifications(NotificationRepository notifications) {
    this.notifications = notifications;
  }

  /** One page of a person's notifications, and their unread ones over all cases. */
  public record NotificationPage(
      List<NotificationItem> items, long total, long unread, int page, int size) {}

  /** {@code false} when this event of the case is already recorded. */
  @Transactional
  public boolean add(String processInstanceId, String kind, String sourceId) {
    return notifications.insert(
            UUID.randomUUID().toString(), processInstanceId, kind, sourceId, now())
        == 1;
  }

  /** What the step asked for is done or no longer needed, so its notification is read. */
  @Transactional
  public void stepEnded(String processInstanceId, String stepId) {
    notifications.markDone(processInstanceId, TO_DO, stepId, now());
  }

  @Transactional(readOnly = true)
  public NotificationPage of(
      String username, String processInstanceId, boolean unreadOnly, int page, int size) {
    Instant since = now().minus(KEPT);
    PageRequest wanted =
        PageRequest.of(Math.clamp(page, 0, MAX_PAGE), Math.clamp(size, 1, MAX_PAGE_SIZE));
    Page<NotificationItem> found =
        notifications.of(
            username,
            processInstanceId == null ? "" : processInstanceId.strip(),
            unreadOnly,
            since,
            wanted);
    return new NotificationPage(
        found.getContent(),
        found.getTotalElements(),
        notifications.countUnread(username, since),
        found.getNumber(),
        found.getSize());
  }

  /** Marks the person's own among {@code ids}; answers how many are left unread. */
  @Transactional
  public long markRead(String username, Collection<UUID> ids) {
    notifications.markRead(username, ids.stream().map(UUID::toString).toList(), now());
    return notifications.countUnread(username, now().minus(KEPT));
  }

  @Scheduled(cron = "0 30 3 * * *")
  @Transactional
  public void deleteOld() {
    int deleted = notifications.deleteOlderThan(now().minus(KEPT));
    log.info("Deleted {} notifications older than {} days", deleted, KEPT.toDays());
  }

  private static Instant now() {
    return Instant.now().truncatedTo(ChronoUnit.MICROS);
  }
}
