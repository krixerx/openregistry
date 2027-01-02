package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The old document table goes only when the document service has every record of it. */
class DropDocumentsTest {

  private final DriverManagerDataSource database =
      new DriverManagerDataSource(
          "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
  private final JdbcTemplate jdbcTemplate = new JdbcTemplate(database);

  @BeforeEach
  void aDatabaseWithAnOldRecord() {
    migrate("2");
    jdbcTemplate.update(
        "insert into documents (id, process_instance_id, category, filename, content_type, s3_key,"
            + " created_at) values ('d-1', 'pi-1', 'c', 'f.pdf', 'application/pdf', 'k', now())");
  }

  private void migrate(String target) {
    Flyway.configure().dataSource(database).target(target).load().migrate();
  }

  @Test
  void aRecordThatWasNeverCopiedStopsTheMigrationAndStays() {
    assertThatThrownBy(() -> migrate("3")).isInstanceOf(FlywayException.class);
    assertThat(jdbcTemplate.queryForObject("select count(*) from documents", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void aTableWhoseRecordsWereAllCopiedIsDropped() {
    jdbcTemplate.update("update documents set moved_at = now()");
    migrate("3");
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from information_schema.tables where lower(table_name) = 'documents'",
                Integer.class))
        .isZero();
  }
}
