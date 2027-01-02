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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Cases the engine has forgotten still count, and the engine is asked only for definitions and open
 * incidents.
 */
@SpringBootTest
class StatisticsServiceTest {

  @Autowired StatisticsService statisticsService;
  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired ObjectMapper objectMapper;
  @MockitoBean EngineClient engineClient;

  @Test
  void theEngineIsAskedOutsideATransaction() {
    AtomicReference<Boolean> inTransaction = new AtomicReference<>();
    when(engineClient.latestProcessDefinitions())
        .thenAnswer(
            inv -> {
              inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
              return List.of();
            });
    LocalDate today = LocalDate.now(ZoneOffset.UTC);

    statisticsService.report(
        new StatisticsQuery(today.minusDays(1), today, ZoneOffset.UTC, Set.of(), Set.of()));

    assertThat(inTransaction.get()).isFalse();
  }

  @Test
  void casesThatEndedWeeksAgoAreCountedWithTheirHumanSteps() {
    String service = "svc-" + UUID.randomUUID();
    Instant today = Instant.now().truncatedTo(ChronoUnit.DAYS);
    Instant longAgo = today.minus(Duration.ofDays(20)).plus(Duration.ofHours(9));
    CaseFixtures caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    for (int i = 0; i < 3; i++) {
      caseFixtures
          .start("pi-" + UUID.randomUUID(), service, "bart", longAgo.plusSeconds(i))
          .openUser("submit", "Task_Submit", "owner-vehicle", null, "bart")
          .complete("submit", "bart", null)
          .openWait("pay", "Task_WaitForPayment")
          .complete("pay", null, null)
          .end("completed", "EndEvent_Approved")
          .apply();
    }
    String running =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), service, "bart", today.plus(Duration.ofHours(1)))
            .openUser("review", "Task_Review", "review", "civil-servant", null)
            .apply();
    when(engineClient.latestProcessDefinitions()).thenReturn(List.of());
    when(engineClient.openIncidents(anyInt()))
        .thenReturn(
            List.of(
                objectMapper.readTree(
                    "{\"id\":\"i1\",\"rootCauseIncidentId\":\"i1\",\"processInstanceId\":\""
                        + running
                        + "\",\"processDefinitionId\":\"d\",\"activityId\":\"Task_Mail\","
                        + "\"incidentType\":\"failedJob\"}")));

    LocalDate to = LocalDate.ofInstant(today, ZoneOffset.UTC).plusDays(1);
    StatisticsReport report =
        statisticsService.report(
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
