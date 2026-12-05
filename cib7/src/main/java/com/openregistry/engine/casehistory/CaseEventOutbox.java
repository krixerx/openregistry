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
 * The case event outbox and its per-case sequence counter, written on the engine's transaction so
 * an event commits or rolls back with the change it reports (docs/cib7.md, "Case events").
 */
@Component
public class CaseEventOutbox {

  /** One pending event: its row id, its sequence number in the case and the event JSON. */
  public record Row(long id, long seq, String payload) {}

  private final JdbcTemplate jdbc;
  private final JsonMapper json = JsonMapper.builder().build();
  private final boolean postgres;

  public CaseEventOutbox(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(dataSource);
    this.postgres =
        Boolean.TRUE.equals(
            jdbc.execute(
                (java.sql.Connection c) ->
                    c.getMetaData()
                        .getDatabaseProductName()
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains("postgres")));
  }

  /** Opens the case's sequence and writes its first event, number 1. */
  void start(String caseId, Instant occurredAt, ObjectNode facts) {
    jdbc.update(
        "insert into or_case_event_seq (process_instance_id, last_seq) values (?, 1)", caseId);
    insert(caseId, 1L, occurredAt, facts);
  }

  /**
   * Writes the case's next event. A case without an open sequence (not started since the outbox
   * existed, or already ended) gets nothing, so a late event never restarts a sequence at 1.
   */
  boolean append(String caseId, Instant occurredAt, ObjectNode facts) {
    int updated =
        jdbc.update(
            "update or_case_event_seq set last_seq = last_seq + 1 where process_instance_id = ?",
            caseId);
    if (updated == 0) {
      return false;
    }
    Long seq =
        jdbc.queryForObject(
            "select last_seq from or_case_event_seq where process_instance_id = ?",
            Long.class,
            caseId);
    insert(caseId, seq, occurredAt, facts);
    return true;
  }

  /** Writes the case's last event and closes its sequence. */
  boolean end(String caseId, Instant occurredAt, ObjectNode facts) {
    if (!append(caseId, occurredAt, facts)) {
      return false;
    }
    jdbc.update("delete from or_case_event_seq where process_instance_id = ?", caseId);
    return true;
  }

  private void insert(String caseId, long seq, Instant occurredAt, ObjectNode facts) {
    ObjectNode event = json.createObjectNode();
    event.put("eventId", UUID.randomUUID().toString());
    event.put("seq", seq);
    event.put("occurredAt", occurredAt.toString());
    event.setAll(facts);
    jdbc.update(
        "insert into or_case_event_outbox (process_instance_id, seq, payload, created_at)"
            + " values (?, ?, ?, ?)",
        caseId,
        seq,
        json.writeValueAsString(event),
        Timestamp.from(Instant.now()));
  }

  /** The cases with pending events, the one with the oldest event first. */
  List<String> pendingCases() {
    return jdbc.queryForList(
        "select process_instance_id from or_case_event_outbox"
            + " group by process_instance_id order by min(id)",
        String.class);
  }

  /**
   * A case's oldest pending events in sequence order. On Postgres the rows are locked for the
   * calling transaction and rows another engine node holds are skipped.
   */
  List<Row> claim(String caseId, int limit) {
    String sql =
        "select id, seq, payload from or_case_event_outbox where process_instance_id = ?"
            + " order by seq limit ?"
            + (postgres ? " for update skip locked" : "");
    return jdbc.query(
        sql, (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3)), caseId, limit);
  }

  boolean holdsBelow(String caseId, long seq) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from or_case_event_outbox where process_instance_id = ? and seq < ?",
            Integer.class,
            caseId,
            seq);
    return count != null && count > 0;
  }

  void deleteUpTo(String caseId, long seq) {
    jdbc.update(
        "delete from or_case_event_outbox where process_instance_id = ? and seq <= ?", caseId, seq);
  }

  /** Pending events and the time the oldest was written, or null when there are none. */
  Backlog backlog() {
    return jdbc.queryForObject(
        "select count(*), min(created_at) from or_case_event_outbox",
        (rs, i) -> {
          Timestamp oldest = rs.getTimestamp(2);
          return new Backlog(rs.getLong(1), oldest == null ? null : oldest.toInstant());
        });
  }

  record Backlog(long pending, Instant oldest) {}
}
