package com.openregistry.backend.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.openregistry.backend.BackendApplication;
import com.openregistry.backend.documents.DocumentServiceClient.OldRecord;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;

/** The one-time copy of the document records, and that no start skips a record. */
class OldRecordsMoveTest {

  private static final Instant T0 = Instant.parse("2026-11-01T08:00:00.123456Z");

  private final String url =
      "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private final DocumentServiceClient service = mock(DocumentServiceClient.class);
  private JdbcTemplate jdbc;

  @BeforeEach
  void migrate() {
    DriverManagerDataSource source = new DriverManagerDataSource(url, "sa", "");
    Flyway.configure().dataSource(source).load().migrate();
    jdbc = new JdbcTemplate(source);
  }

  private void row(String id, String uploader, String systemCategory, Instant createdAt) {
    jdbc.update(
        "insert into documents (id, process_instance_id, category, filename, content_type, s3_key,"
            + " uploader_user_id, system_category, created_at) values (?,?,?,?,?,?,?,?,?)",
        id,
        "pi-1",
        "category-" + id,
        id + ".pdf",
        "application/pdf",
        "process/pi-1/u/" + id + ".pdf",
        uploader,
        systemCategory,
        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
  }

  private void move(Duration wait) {
    new OldRecordsMove(jdbc, service, wait, Duration.ofMillis(5)).afterSingletonsInstantiated();
  }

  private List<String> unmarked() {
    return jdbc.queryForList(
        "select id from documents where moved_at is null order by id", String.class);
  }

  private static ResponseStatusException down() {
    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void everyRecordKeepsItsIdUploaderAndDate() {
    row("b", null, "generated-certificate", T0.plusSeconds(1));
    row("a", "bart", null, T0);

    move(Duration.ZERO);

    ArgumentCaptor<OldRecord> sent = ArgumentCaptor.forClass(OldRecord.class);
    verify(service, times(2)).importRecord(sent.capture());
    assertThat(sent.getAllValues())
        .containsExactly(
            new OldRecord(
                "a",
                new StoredDocument.Owner("case", "pi-1"),
                "category-a",
                "a.pdf",
                "application/pdf",
                "process/pi-1/u/a.pdf",
                "bart",
                null,
                T0),
            new OldRecord(
                "b",
                new StoredDocument.Owner("case", "pi-1"),
                "category-b",
                "b.pdf",
                "application/pdf",
                "process/pi-1/u/b.pdf",
                null,
                "generated-certificate",
                T0.plusSeconds(1)));
    assertThat(unmarked()).isEmpty();
  }

  @Test
  void aSecondStartCallsNothingAndARecordAddedLaterIsCopied() {
    row("a", "bart", null, T0);
    move(Duration.ZERO);
    reset(service);

    move(Duration.ZERO);
    verifyNoInteractions(service);

    row("late", "bart", null, T0);
    move(Duration.ZERO);
    ArgumentCaptor<OldRecord> sent = ArgumentCaptor.forClass(OldRecord.class);
    verify(service).importRecord(sent.capture());
    assertThat(sent.getValue().id()).isEqualTo("late");
  }

  @Test
  void aServiceThatIsStillStartingIsWaitedFor() {
    row("a", "bart", null, T0);
    doThrow(down()).doThrow(down()).doNothing().when(service).importRecord(any());

    move(Duration.ofSeconds(10));

    verify(service, times(3)).importRecord(any());
    assertThat(unmarked()).isEmpty();
  }

  @Test
  void aFailureStopsTheStartAndTheNextOneContinues() {
    row("a", "bart", null, T0);
    row("b", "bart", null, T0.plusSeconds(1));
    doNothing().doThrow(down()).when(service).importRecord(any());

    assertThatThrownBy(() -> move(Duration.ZERO)).isInstanceOf(IllegalStateException.class);

    assertThat(unmarked()).containsExactly("b");
  }

  @Test
  void aRefusedRecordStopsTheStartAtOnce() {
    row("a", "bart", null, T0);
    doThrow(new DocumentRefusedException("no")).when(service).importRecord(any());

    assertThatThrownBy(() -> move(Duration.ofMinutes(5)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("refused document a");
    verify(service, times(1)).importRecord(any());
    verify(service, never()).find(any());
    assertThat(unmarked()).containsExactly("a");
  }

  @Test
  void theBackendStartsWithTheServiceDownOnlyWhenEveryRecordIsCopied() throws Exception {
    row("a", "bart", null, T0);
    int closedPort = freePort();

    assertThatThrownBy(() -> start(closedPort).close())
        .hasStackTraceContaining("did not take document a");

    jdbc.update("update documents set moved_at = current_timestamp");
    try (ConfigurableApplicationContext backend = start(closedPort)) {
      assertThat(backend.isRunning()).isTrue();
    }
  }

  private ConfigurableApplicationContext start(int servicePort) {
    return new SpringApplicationBuilder(BackendApplication.class)
        .run(
            "--spring.datasource.url=" + url,
            "--spring.datasource.username=sa",
            "--server.port=0",
            "--app.documents.url=http://127.0.0.1:" + servicePort,
            "--app.documents.move-wait=0s",
            "--app.documents.move-pause=1ms");
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
