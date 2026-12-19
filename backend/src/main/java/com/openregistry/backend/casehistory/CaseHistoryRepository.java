package com.openregistry.backend.casehistory;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Case history records by process instance id. */
public interface CaseHistoryRepository
    extends JpaRepository<CaseHistory, String>, JpaSpecificationExecutor<CaseHistory> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select c from CaseHistory c where c.processInstanceId = :id")
  Optional<CaseHistory> lockById(@Param("id") String processInstanceId);

  @Query(
      "select c from CaseHistory c where c.startedBy = :user and c.status <> 'deleted'"
          + " order by c.startedAt desc, c.processInstanceId")
  Page<CaseHistory> startedBy(@Param("user") String username, Pageable page);

  /** The assisted cases of a personal code still owned by the person, not yet by an account. */
  @Query(
      "select c.processInstanceId from CaseHistory c where c.applicantCode = :code"
          + " and c.startedBy like 'person:%' and c.status <> 'deleted'")
  List<String> unlinkedIdsOf(@Param("code") String personalCode);

  @Query("select count(c) from CaseHistory c where c.startedBy = :user and c.status <> 'deleted'")
  long countStartedBy(@Param("user") String username);

  @Query(
      "select c.processInstanceId from CaseHistory c where c.startedBy = :user"
          + " and c.status <> 'deleted' order by c.startedAt desc, c.processInstanceId")
  List<String> idsStartedBy(@Param("user") String username, Pageable page);

  /** Running cases of the user none of whose user steps is completed, newest first. */
  @Query(
      "select c.processInstanceId from CaseHistory c where c.startedBy = :user"
          + " and c.status = 'running' and not exists (select s from CaseHistoryStep s"
          + " where s.processInstanceId = c.processInstanceId and s.kind = 'user'"
          + " and s.status = 'completed') order by c.startedAt desc, c.processInstanceId")
  List<String> draftIdsStartedBy(@Param("user") String username);

  @Query(
      "select c from CaseHistory c where c.status <> 'deleted' and c.startedAt >= :from"
          + " and c.startedAt < :to order by c.startedAt, c.processInstanceId")
  List<CaseHistory> startedBetween(
      @Param("from") Instant from, @Param("to") Instant to, Pageable page);

  @Query(
      "select c from CaseHistory c where c.status <> 'deleted' and c.startedAt >= :from"
          + " and c.startedAt < :to and c.serviceKey in :services"
          + " order by c.startedAt, c.processInstanceId")
  List<CaseHistory> startedBetween(
      @Param("from") Instant from,
      @Param("to") Instant to,
      @Param("services") Collection<String> services,
      Pageable page);
}
