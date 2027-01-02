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

/** Records what applicants are told, in the transaction of the event itself. */
@Service
public class Notifications {

  public static final String CERTIFICATE_ISSUED = "certificate_issued";
  public static final String SENT_BACK = "sent_back";
  public static final String PAYMENT_DUE = "payment_due";
  public static final String CERTIFICATE_WITHDRAWN = "certificate_withdrawn";

  /** A certificate is withdrawn only once, so this needs no id. */
  public static final String WITHDRAWAL = "withdrawal";

  static final Duration KEPT = Duration.ofDays(90);
  static final int MAX_PAGE_SIZE = 200;

  /** A larger page would overflow the offset of the query. */
  private static final int MAX_PAGE = 1_000_000;

  /** Read automatically when their step ends. */
  private static final List<String> TO_DO = List.of(SENT_BACK, PAYMENT_DUE);

  private static final Logger log = LoggerFactory.getLogger(Notifications.class);

  private final NotificationRepository notificationRepository;

  Notifications(NotificationRepository notificationRepository) {
    this.notificationRepository = notificationRepository;
  }

  /** {@code unread} counts over all cases. */
  public record NotificationPage(
      List<NotificationItem> items, long total, long unread, int page, int size) {}

  /** False when the event is already recorded. */
  @Transactional
  public boolean add(String processInstanceId, String kind, String sourceId) {
    return notificationRepository.insert(
            UUID.randomUUID().toString(), processInstanceId, kind, sourceId, now())
        == 1;
  }

  /** What the step asked for is over, so its notification counts as read. */
  @Transactional
  public void stepEnded(String processInstanceId, String stepId) {
    notificationRepository.markDone(processInstanceId, TO_DO, stepId, now());
  }

  @Transactional(readOnly = true)
  public NotificationPage of(
      String username, String processInstanceId, boolean unreadOnly, int page, int size) {
    Instant since = now().minus(KEPT);
    PageRequest wanted =
        PageRequest.of(Math.clamp(page, 0, MAX_PAGE), Math.clamp(size, 1, MAX_PAGE_SIZE));
    Page<NotificationItem> found =
        notificationRepository.of(
            username,
            processInstanceId == null ? "" : processInstanceId.strip(),
            unreadOnly,
            since,
            wanted);
    return new NotificationPage(
        found.getContent(),
        found.getTotalElements(),
        notificationRepository.countUnread(username, since),
        found.getNumber(),
        found.getSize());
  }

  /** Answers how many stay unread. */
  @Transactional
  public long markRead(String username, Collection<UUID> ids) {
    notificationRepository.markRead(username, ids.stream().map(UUID::toString).toList(), now());
    return notificationRepository.countUnread(username, now().minus(KEPT));
  }

  @Scheduled(cron = "0 30 3 * * *")
  @Transactional
  public void deleteOld() {
    int deleted = notificationRepository.deleteOlderThan(now().minus(KEPT));
    log.info("Deleted {} notifications older than {} days", deleted, KEPT.toDays());
  }

  private static Instant now() {
    return Instant.now().truncatedTo(ChronoUnit.MICROS);
  }
}
