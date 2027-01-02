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
 * The settings and decisions of automatic assignment, and the workload of reviewers from the case
 * history.
 */
@Repository
public class AssignmentStore {

  public record ReviewerSettings(boolean available, int maxOpen) {}

  public record Decision(
      String stepId,
      String processInstanceId,
      String caseNumber,
      String serviceKey,
      String taskName,
      String assignee,
      String reason,
      Instant decidedAt) {}

  private final JdbcTemplate jdbcTemplate;

  public AssignmentStore(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  public boolean isAutomatic(String serviceKey) {
    return jdbcTemplate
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
        jdbcTemplate.queryForList(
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
    jdbcTemplate.query(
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
   * Anyone who completed or holds a task of the group since {@code since}, or was set up by an
   * administrator.
   */
  public Set<String> reviewers(String group, Instant since) {
    Set<String> names = new LinkedHashSet<>();
    names.addAll(
        jdbcTemplate.queryForList(
            "select distinct completed_by from case_history_step where kind = 'user'"
                + " and status = 'completed' and candidate_group = ? and completed_by is not null"
                + " and ended_at >= ?",
            String.class,
            group,
            Timestamp.from(since)));
    names.addAll(
        jdbcTemplate.queryForList(
            "select distinct assignee from case_history_step where kind = 'user'"
                + " and status = 'open' and candidate_group = ? and assignee is not null",
            String.class,
            group));
    names.addAll(
        jdbcTemplate.queryForList("select username from assignment_reviewer", String.class));
    names.removeIf(name -> name.startsWith("person:"));
    return names;
  }

  public Map<String, Long> completed(String group, Instant since) {
    Map<String, Long> counts = new HashMap<>();
    jdbcTemplate.query(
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

  /** In every service, including tasks just claimed that the case history does not show yet. */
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
    jdbcTemplate.query(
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
    return jdbcTemplate.queryForObject(
            "select count(*) from assignment_record where step_id = ?", Integer.class, stepId)
        > 0;
  }

  /** {@code false} when the task was decided already. */
  public boolean record(
      String stepId, String processInstanceId, String assignee, String reason, Instant at) {
    try {
      jdbcTemplate.update(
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
    return jdbcTemplate.query(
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
    if (jdbcTemplate.update(update, updateArgs) > 0) {
      return;
    }
    try {
      jdbcTemplate.update(insert, insertArgs);
    } catch (DuplicateKeyException e) {
      jdbcTemplate.update(update, updateArgs);
    }
  }
}
