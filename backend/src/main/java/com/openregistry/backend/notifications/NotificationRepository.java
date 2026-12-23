package com.openregistry.backend.notifications;

import java.time.Instant;
import java.util.Collection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The notifications; every read and mark for a person is limited to their cases in the query. */
interface NotificationRepository extends Repository<Notification, String> {

  /**
   * Returns 0 for an event already recorded. A violated constraint would abort the caller's
   * transaction on Postgres, so the duplicate must not raise.
   */
  @Modifying
  @Query(
      nativeQuery = true,
      value =
          "insert into notifications (id, process_instance_id, kind, source_id, created_at)"
              + " values (:id, :case, :kind, :source, :now) on conflict do nothing")
  int insert(
      @Param("id") String id,
      @Param("case") String processInstanceId,
      @Param("kind") String kind,
      @Param("source") String sourceId,
      @Param("now") Instant now);

  /** An empty {@code processInstanceId} means every case. */
  @Query(
      value =
          "select new com.openregistry.backend.notifications.NotificationItem(n.id, n.kind,"
              + " n.processInstanceId, c.caseNumber, c.serviceKey, n.createdAt, n.readAt)"
              + " from Notification n join CaseHistory c"
              + " on c.processInstanceId = n.processInstanceId"
              + " where c.startedBy = :user and c.status <> 'deleted' and n.createdAt >= :since"
              + " and (:case = '' or n.processInstanceId = :case)"
              + " and (:unreadOnly = false or n.readAt is null)"
              + " order by n.createdAt desc, n.id",
      countQuery =
          "select count(n) from Notification n join CaseHistory c"
              + " on c.processInstanceId = n.processInstanceId"
              + " where c.startedBy = :user and c.status <> 'deleted' and n.createdAt >= :since"
              + " and (:case = '' or n.processInstanceId = :case)"
              + " and (:unreadOnly = false or n.readAt is null)")
  Page<NotificationItem> of(
      @Param("user") String username,
      @Param("case") String processInstanceId,
      @Param("unreadOnly") boolean unreadOnly,
      @Param("since") Instant since,
      Pageable page);

  @Query(
      "select count(n) from Notification n join CaseHistory c"
          + " on c.processInstanceId = n.processInstanceId"
          + " where c.startedBy = :user and c.status <> 'deleted' and n.createdAt >= :since"
          + " and n.readAt is null")
  long countUnread(@Param("user") String username, @Param("since") Instant since);

  @Modifying
  @Query(
      "update Notification n set n.readAt = :now where n.id in :ids and n.readAt is null"
          + " and n.processInstanceId in (select c.processInstanceId from CaseHistory c"
          + " where c.startedBy = :user and c.status <> 'deleted')")
  int markRead(
      @Param("user") String username,
      @Param("ids") Collection<String> ids,
      @Param("now") Instant now);

  @Modifying
  @Query(
      "update Notification n set n.readAt = :now where n.processInstanceId = :case"
          + " and n.sourceId = :source and n.kind in :kinds and n.readAt is null")
  int markDone(
      @Param("case") String processInstanceId,
      @Param("kinds") Collection<String> kinds,
      @Param("source") String sourceId,
      @Param("now") Instant now);

  @Modifying
  @Query("delete from Notification n where n.createdAt < :before")
  int deleteOlderThan(@Param("before") Instant before);
}
