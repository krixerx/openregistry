package com.openregistry.backend.assignment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The assignment settings and records, and the reviewer workload read from the case history steps.
 * Each query is scoped to one candidate group or one set of users in SQL.
 */
@Repository
public class AssignmentStore {

  /** An administrator's settings for one reviewer. */
  public record ReviewerSettings(boolean available, int maxOpen) {}

  /** One decided task. */
  public record Decision(
      String stepId,
      String processInstanceId,
      String caseNumber,
      String serviceKey,
      String taskName,
      String assignee,
      String reason,
      Instant decidedAt) {}

  private final JdbcTemplate jdbc;

  public AssignmentStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public boolean isAutomatic(String serviceKey) {
    return jdbc
        .queryForList(
            "select automatic from assignment_service where service_key = ?",
            Boolean.class,
            serviceKey)
        .stream()
        .findFirst()
        .orElse(false);
  }

  public Set<String> automaticServices() {
    return new LinkedHashSet<>(
        jdbc.queryForList(
            "select service_key from assignment_service where automatic = true", String.class));
  }

  public void setAutomatic(String serviceKey, boolean automatic, String by, Instant at) {
    upsert(
        "update assignment_service set automatic = ?, changed_by = ?, changed_at = ?"
            + " where service_key = ?",
        new Object[] {automatic, by, Timestamp.from(at), serviceKey},
        "insert into assignment_service (service_key, automatic, changed_by, changed_at)"
            + " values (?, ?, ?, ?)",
        new Object[] {serviceKey, automatic, by, Timestamp.from(at)});
  }

  public Map<String, ReviewerSettings> reviewerSettings() {
    Map<String, ReviewerSettings> settings = new HashMap<>();
    jdbc.query(
        "select username, available, max_open from assignment_reviewer",
        rs -> {
          settings.put(
              rs.getString("username"),
              new ReviewerSettings(rs.getBoolean("available"), rs.getInt("max_open")));
        });
    return settings;
  }

  public void setReviewer(String username, boolean available, int maxOpen, String by, Instant at) {
    upsert(
        "update assignment_reviewer set available = ?, max_open = ?, changed_by = ?,"
            + " changed_at = ? where username = ?",
        new Object[] {available, maxOpen, by, Timestamp.from(at), username},
        "insert into assignment_reviewer (username, available, max_open, changed_by, changed_at)"
            + " values (?, ?, ?, ?, ?)",
        new Object[] {username, available, maxOpen, by, Timestamp.from(at)});
  }

  /**
   * Who reviews for the group: anyone who completed or holds one of its tasks since {@code since},
   * and anyone an administrator has set up.
   */
  public Set<String> reviewers(String group, Instant since) {
    Set<String> names = new LinkedHashSet<>();
    names.addAll(
        jdbc.queryForList(
            "select distinct completed_by from case_history_step where kind = 'user'"
                + " and status = 'completed' and candidate_group = ? and completed_by is not null"
                + " and ended_at >= ?",
            String.class,
            group,
            Timestamp.from(since)));
    names.addAll(
        jdbc.queryForList(
            "select distinct assignee from case_history_step where kind = 'user'"
                + " and status = 'open' and candidate_group = ? and assignee is not null",
            String.class,
            group));
    names.addAll(jdbc.queryForList("select username from assignment_reviewer", String.class));
    names.removeIf(name -> name.startsWith("person:"));
    return names;
  }

  /** Tasks of the group each user completed since {@code since}. */
  public Map<String, Long> completed(String group, Instant since) {
    Map<String, Long> counts = new HashMap<>();
    jdbc.query(
        "select completed_by, count(*) as n from case_history_step where kind = 'user'"
            + " and status = 'completed' and candidate_group = ? and completed_by is not null"
            + " and ended_at >= ? group by completed_by",
        rs -> {
          counts.put(rs.getString("completed_by"), rs.getLong("n"));
        },
        group,
        Timestamp.from(since));
    return counts;
  }

  /**
   * Open user tasks assigned to each of {@code users}, in any service, including tasks this rule
   * claimed whose assignment the case history has not received yet.
   */
  public Map<String, Integer> open(Set<String> users) {
    Map<String, Integer> counts = new HashMap<>();
    if (users.isEmpty()) {
      return counts;
    }
    String marks = String.join(",", users.stream().map(u -> "?").toList());
    Object[] args = new Object[users.size() * 2];
    Object[] names = users.toArray();
    System.arraycopy(names, 0, args, 0, names.length);
    System.arraycopy(names, 0, args, names.length, names.length);
    jdbc.query(
        "select assignee, count(*) as n from ("
            + " select assignee from case_history_step where kind = 'user'"
            + " and status = 'open' and assignee in ("
            + marks
            + ") union all"
            + " select r.assignee from assignment_record r"
            + " join case_history_step s on s.step_id = r.step_id"
            + " where s.status = 'open' and s.assignee is null and r.assignee in ("
            + marks
            + ")) x group by assignee",
        rs -> {
          counts.put(rs.getString("assignee"), rs.getInt("n"));
        },
        args);
    return counts;
  }

  public boolean isDecided(String stepId) {
    return jdbc.queryForObject(
            "select count(*) from assignment_record where step_id = ?", Integer.class, stepId)
        > 0;
  }

  /** {@code false} when the task was decided already. */
  public boolean record(
      String stepId, String processInstanceId, String assignee, String reason, Instant at) {
    try {
      jdbc.update(
          "insert into assignment_record (step_id, process_instance_id, assignee, reason,"
              + " decided_at) values (?, ?, ?, ?, ?)",
          stepId,
          processInstanceId,
          assignee,
          reason.length() > 2000 ? reason.substring(0, 2000) : reason,
          Timestamp.from(at));
      return true;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  public List<Decision> recent(int limit) {
    return jdbc.query(
        "select r.step_id, r.process_instance_id, c.case_number, c.service_key, s.name,"
            + " r.assignee, r.reason, r.decided_at from assignment_record r"
            + " left join case_history c on c.process_instance_id = r.process_instance_id"
            + " left join case_history_step s on s.step_id = r.step_id"
            + " order by r.decided_at desc limit ?",
        (rs, row) ->
            new Decision(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                rs.getString(6),
                rs.getString(7),
                rs.getTimestamp(8).toInstant()),
        limit);
  }

  private void upsert(String update, Object[] updateArgs, String insert, Object[] insertArgs) {
    if (jdbc.update(update, updateArgs) > 0) {
      return;
    }
    try {
      jdbc.update(insert, insertArgs);
    } catch (DuplicateKeyException e) {
      jdbc.update(update, updateArgs);
    }
  }
}
