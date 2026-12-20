package com.openregistry.backend.casehistory;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The steps of case history records. */
public interface CaseHistoryStepRepository extends JpaRepository<CaseHistoryStep, String> {

  Optional<CaseHistoryStep> findByStepId(String stepId);

  Optional<CaseHistoryStep> findByProcessInstanceIdAndStepId(
      String processInstanceId, String stepId);

  List<CaseHistoryStep> findByProcessInstanceIdOrderByPosition(String processInstanceId);

  List<CaseHistoryStep> findByProcessInstanceIdInAndStatusOrderByPosition(
      Collection<String> processInstanceIds, String status);

  int countByProcessInstanceId(String processInstanceId);

  void deleteByProcessInstanceId(String processInstanceId);

  @Query(
      "select count(s) > 0 from CaseHistoryStep s where s.processInstanceId = :id"
          + " and s.kind = 'user' and s.status = 'completed'")
  boolean hasCompletedUserStep(@Param("id") String processInstanceId);

  @Query(
      "select s.completedBy from CaseHistoryStep s where s.processInstanceId = :id"
          + " and s.kind = 'user' and s.status = 'completed' and s.completedBy is not null")
  Set<String> completedUserStepAssignees(@Param("id") String processInstanceId);

  @Query(
      "select s from CaseHistoryStep s where s.processInstanceId = :id and s.kind = 'user'"
          + " and s.status = 'completed' order by s.position desc")
  List<CaseHistoryStep> completedUserStepsLatestFirst(
      @Param("id") String processInstanceId, Pageable page);

  @Query(
      "select s from CaseHistoryStep s where s.processInstanceId in (select c.processInstanceId"
          + " from CaseHistory c where c.status <> 'deleted' and c.startedAt >= :from"
          + " and c.startedAt < :to) order by s.processInstanceId, s.position")
  List<CaseHistoryStep> ofCasesStartedBetween(
      @Param("from") Instant from, @Param("to") Instant to, Pageable page);

  @Query(
      "select s from CaseHistoryStep s where s.processInstanceId in (select c.processInstanceId"
          + " from CaseHistory c where c.status <> 'deleted' and c.startedAt >= :from"
          + " and c.startedAt < :to and c.serviceKey in :services)"
          + " order by s.processInstanceId, s.position")
  List<CaseHistoryStep> ofCasesStartedBetween(
      @Param("from") Instant from,
      @Param("to") Instant to,
      @Param("services") Collection<String> services,
      Pageable page);
}
