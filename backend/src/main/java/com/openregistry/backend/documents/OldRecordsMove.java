package com.openregistry.backend.documents;

import com.openregistry.backend.documents.DocumentServiceClient.OldRecord;
import com.openregistry.backend.documents.StoredDocument.Owner;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Copies the document records this backend used to keep to the document service, before the port
 * opens. A record that cannot be copied stops the start, or a case would miss its documents.
 */
@Component
public class OldRecordsMove implements SmartInitializingSingleton {

  private static final Logger LOG = LoggerFactory.getLogger(OldRecordsMove.class);

  private final JdbcTemplate jdbc;
  private final DocumentServiceClient service;
  private final Duration wait;
  private final Duration pause;

  public OldRecordsMove(
      JdbcTemplate jdbc,
      DocumentServiceClient service,
      @Value("${app.documents.move-wait}") Duration wait,
      @Value("${app.documents.move-pause}") Duration pause) {
    this.jdbc = jdbc;
    this.service = service;
    this.wait = wait;
    this.pause = pause;
  }

  @Override
  public void afterSingletonsInstantiated() {
    List<OldRecord> left =
        jdbc.query(
            "select * from documents where moved_at is null order by created_at, id",
            (row, n) ->
                new OldRecord(
                    row.getString("id"),
                    Owner.ofCase(row.getString("process_instance_id")),
                    row.getString("category"),
                    row.getString("filename"),
                    row.getString("content_type"),
                    row.getString("s3_key"),
                    row.getString("uploader_user_id"),
                    row.getString("system_category"),
                    row.getObject("created_at", OffsetDateTime.class).toInstant()));
    if (left.isEmpty()) {
      return;
    }
    Instant deadline = Instant.now().plus(wait);
    for (OldRecord row : left) {
      move(row, deadline);
    }
    LOG.info("Copied {} document records to the document service", left.size());
  }

  private void move(OldRecord row, Instant deadline) {
    while (true) {
      try {
        service.importRecord(row);
        jdbc.update(
            "update documents set moved_at = ? where id = ?",
            OffsetDateTime.now(ZoneOffset.UTC),
            row.id());
        return;
      } catch (ResponseStatusException e) {
        if (Instant.now().isAfter(deadline)) {
          throw new IllegalStateException(
              "The document service did not take document " + row.id() + " in " + wait, e);
        }
        sleep();
      } catch (DocumentRefusedException e) {
        throw new IllegalStateException("The document service refused document " + row.id(), e);
      }
    }
  }

  private void sleep() {
    try {
      Thread.sleep(pause);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while copying document records", e);
    }
  }
}
