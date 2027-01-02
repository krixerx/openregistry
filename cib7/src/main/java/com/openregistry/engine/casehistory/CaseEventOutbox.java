package com.openregistry.engine.casehistory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The case events waiting for delivery, written in the engine's transaction so they roll back with
 * it (docs/cib7.md, "Case events").
 */
@Component
public class CaseEventOutbox {

  public record Row(long id, long seq, String payload) {}

  private final JdbcTemplate jdbcTemplate;
  private final JsonMapper jsonMapper = JsonMapper.builder().build();
  private final boolean postgres;

  public CaseEventOutbox(DataSource dataSource) {
    this.jdbcTemplate = new JdbcTemplate(dataSource);
    this.postgres =
        Boolean.TRUE.equals(
            jdbcTemplate.execute(
                (java.sql.Connection c) ->
                    c.getMetaData()
                        .getDatabaseProductName()
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains("postgres")));
  }

  void start(String caseId, Instant occurredAt, ObjectNode facts) {
    jdbcTemplate.update(
        "insert into or_case_event_seq (process_instance_id, last_seq) values (?, 1)", caseId);
    insert(caseId, 1L, occurredAt, facts);
  }

  /** Writes nothing for a case without an open sequence, so a late event never restarts it at 1. */
  boolean append(String caseId, Instant occurredAt, ObjectNode facts) {
    int updated =
        jdbcTemplate.update(
            "update or_case_event_seq set last_seq = last_seq + 1 where process_instance_id = ?",
            caseId);
    if (updated == 0) {
      return false;
    }
    Long seq =
        jdbcTemplate.queryForObject(
            "select last_seq from or_case_event_seq where process_instance_id = ?",
            Long.class,
            caseId);
    insert(caseId, seq, occurredAt, facts);
    return true;
  }

  boolean end(String caseId, Instant occurredAt, ObjectNode facts) {
    if (!append(caseId, occurredAt, facts)) {
      return false;
    }
    jdbcTemplate.update("delete from or_case_event_seq where process_instance_id = ?", caseId);
    return true;
  }

  private void insert(String caseId, long seq, Instant occurredAt, ObjectNode facts) {
    ObjectNode event = jsonMapper.createObjectNode();
    event.put("eventId", UUID.randomUUID().toString());
    event.put("seq", seq);
    event.put("occurredAt", occurredAt.toString());
    event.setAll(facts);
    jdbcTemplate.update(
        "insert into or_case_event_outbox (process_instance_id, seq, payload, created_at)"
            + " values (?, ?, ?, ?)",
        caseId,
        seq,
        jsonMapper.writeValueAsString(event),
        Timestamp.from(Instant.now()));
  }

  /** The case with the oldest event first. */
  List<String> pendingCases() {
    return jdbcTemplate.queryForList(
        "select process_instance_id from or_case_event_outbox"
            + " group by process_instance_id order by min(id)",
        String.class);
  }

  /** On Postgres skips rows another engine node holds. */
  List<Row> claim(String caseId, int limit) {
    String sql =
        "select id, seq, payload from or_case_event_outbox where process_instance_id = ?"
            + " order by seq limit ?"
            + (postgres ? " for update skip locked" : "");
    return jdbcTemplate.query(
        sql, (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3)), caseId, limit);
  }

  boolean holdsBelow(String caseId, long seq) {
    Integer count =
        jdbcTemplate.queryForObject(
            "select count(*) from or_case_event_outbox where process_instance_id = ? and seq < ?",
            Integer.class,
            caseId,
            seq);
    return count != null && count > 0;
  }

  void deleteUpTo(String caseId, long seq) {
    jdbcTemplate.update(
        "delete from or_case_event_outbox where process_instance_id = ? and seq <= ?", caseId, seq);
  }

  /** The time is null when nothing waits. */
  Backlog backlog() {
    return jdbcTemplate.queryForObject(
        "select count(*), min(created_at) from or_case_event_outbox",
        (rs, i) -> {
          Timestamp oldest = rs.getTimestamp(2);
          return new Backlog(rs.getLong(1), oldest == null ? null : oldest.toInstant());
        });
  }

  record Backlog(long pending, Instant oldest) {}
}
