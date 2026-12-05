package com.openregistry.backend.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.engine.EngineClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/**
 * Statistics read from the case history store: cases the engine forgot long ago still count, and
 * the engine is asked only for its definitions and its open runtime incidents.
 */
@SpringBootTest
class StatisticsServiceTest {

  @Autowired StatisticsService statistics;
  @Autowired CaseHistoryIngest ingest;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @Test
  void casesThatEndedWeeksAgoAreCountedWithTheirHumanSteps() {
    String service = "svc-" + UUID.randomUUID();
    Instant today = Instant.now().truncatedTo(ChronoUnit.DAYS);
    Instant longAgo = today.minus(Duration.ofDays(20)).plus(Duration.ofHours(9));
    CaseFixtures fixtures = new CaseFixtures(ingest, json);
    for (int i = 0; i < 3; i++) {
      fixtures
          .start("pi-" + UUID.randomUUID(), service, "bart", longAgo.plusSeconds(i))
          .openUser("submit", "Task_Submit", "owner-vehicle", null, "bart")
          .complete("submit", "bart", null)
          .openWait("pay", "Task_WaitForPayment")
          .complete("pay", null, null)
          .end("completed", "EndEvent_Approved")
          .apply();
    }
    String running =
        fixtures
            .start("pi-" + UUID.randomUUID(), service, "bart", today.plus(Duration.ofHours(1)))
            .openUser("review", "Task_Review", "review", "civil-servant", null)
            .apply();
    when(engine.latestProcessDefinitions()).thenReturn(List.of());
    when(engine.openIncidents(anyInt()))
        .thenReturn(
            List.of(
                json.readTree(
                    "{\"id\":\"i1\",\"rootCauseIncidentId\":\"i1\",\"processInstanceId\":\""
                        + running
                        + "\",\"processDefinitionId\":\"d\",\"activityId\":\"Task_Mail\","
                        + "\"incidentType\":\"failedJob\"}")));

    LocalDate to = LocalDate.ofInstant(today, ZoneOffset.UTC).plusDays(1);
    StatisticsReport report =
        statistics.report(
            new StatisticsQuery(to.minusDays(30), to, ZoneOffset.UTC, Set.of(service), Set.of()));

    assertThat(report.totals().started()).isEqualTo(4);
    assertThat(report.totals().completed()).isEqualTo(3);
    assertThat(report.totals().failed()).isEqualTo(1);
    assertThat(report.outcomes().approved()).isEqualTo(3);
    assertThat(report.tasks())
        .extracting(StatisticsReport.TaskOption::id)
        .containsExactlyInAnyOrder(
            service + ":Task_Submit", service + ":Task_WaitForPayment", service + ":Task_Review");
    assertThat(report.failures())
        .extracting(StatisticsReport.Failure::task)
        .containsExactly("Task_Mail");
  }
}
