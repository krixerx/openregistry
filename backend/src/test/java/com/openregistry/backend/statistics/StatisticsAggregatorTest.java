package com.openregistry.backend.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.statistics.StatisticsAggregator.CaseRow;
import com.openregistry.backend.statistics.StatisticsAggregator.StepRow;
import com.openregistry.backend.statistics.StatisticsReport.BackOffice;
import com.openregistry.backend.statistics.StatisticsReport.Counts;
import com.openregistry.backend.statistics.StatisticsReport.Outcomes;
import com.openregistry.backend.statistics.StatisticsReport.PathCounts;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The counting rules of docs/statistics.md, checked against hand-written case history rows. */
class StatisticsAggregatorTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate DAY1 = LocalDate.parse("2026-10-01");
  private static final LocalDate DAY2 = LocalDate.parse("2026-10-02");

  private static JsonNode json(String text) {
    return MAPPER.readTree(text.replace('\'', '"'));
  }

  private static JsonNode definition(String key, String name) {
    return json("{'key':'" + key + "','name':'" + name + "'}");
  }

  private static Instant at(String time) {
    return Instant.parse(time);
  }

  private static CaseRow caseRow(String id, String key, String start, String status) {
    return caseRow(id, key, start, status, null, "bart", null);
  }

  private static CaseRow caseRow(
      String id, String key, String start, String status, String outcome, String user, Long ms) {
    Instant started = at(start);
    return new CaseRow(
        id,
        key,
        "CN-" + id,
        user,
        status,
        outcome,
        started,
        ms == null ? null : started.plusMillis(ms));
  }

  private static StepRow step(String caseId, String taskKey, boolean user, Long durationMs) {
    Instant created = at("2026-10-01T09:00:00Z");
    return new StepRow(
        caseId,
        taskKey,
        "Name of " + taskKey,
        user,
        durationMs == null ? "open" : "completed",
        null,
        created,
        durationMs == null ? null : created.plusMillis(durationMs));
  }

  private static StepRow userStep(String caseId, String taskKey, String assignee, boolean done) {
    Instant created = at("2026-10-01T09:00:00Z");
    return new StepRow(
        caseId,
        taskKey,
        taskKey,
        true,
        done ? "completed" : "open",
        assignee,
        created,
        done ? created.plusSeconds(60) : null);
  }

  /** A runtime incident row; {@code pi} is the instance the copy sits on. */
  private static JsonNode incident(String id, String rootCause, String pi, String definitionId) {
    return json(
        "{'id':'"
            + id
            + "','rootCauseIncidentId':'"
            + rootCause
            + "','processInstanceId':'"
            + pi
            + "','processDefinitionId':'"
            + definitionId
            + "','activityId':'Task_Call',"
            + "'incidentTimestamp':'2026-10-01T10:00:00.000+0000','incidentType':'failedJob',"
            + "'incidentMessage':'Connection refused'}");
  }

  private static StatisticsQuery query(Set<String> tasks) {
    return new StatisticsQuery(DAY1, DAY2, TALLINN, Set.of(), tasks);
  }

  private final List<JsonNode> definitions =
      List.of(definition("vehicle", "Vehicle registration"), definition("business", "Business"));

  private final List<CaseRow> cases =
      List.of(
          caseRow("p1", "vehicle", "2026-10-01T08:00:00Z", "completed"),
          caseRow("p2", "vehicle", "2026-10-01T09:00:00Z", "running"),
          caseRow("p3", "vehicle", "2026-10-02T09:00:00Z", "running"),
          caseRow("p4", "business", "2026-10-02T09:00:00Z", "cancelled"),
          caseRow("p5", "business", "2026-10-02T09:00:00Z", "completed"));

  // p3's co-owner signature runs in a called sub-process; its step is already in p3's record.
  private final List<StepRow> steps =
      List.of(
          step("p1", "Task_Review", true, 1000L),
          step("p2", "Task_Review", true, null),
          step("p3", "ReceiveTask_OwnerConfirmation", false, null),
          step("p5", "Task_Check", true, 3000L));

  // p3 failed in its sub-process: a root-cause incident there and a propagated copy on p3.
  private final List<JsonNode> openIncidents =
      List.of(incident("i1", "i1", "sub-1", "sub:1:d"), incident("i2", "i1", "p3", "vehicle:1:d"));

  private final Map<String, String> activityNames =
      Map.of("sub:1:d:Task_Call", "Call the registry");

  private StatisticsReport aggregate(StatisticsQuery query) {
    return StatisticsAggregator.aggregate(
        query, definitions, cases, steps, openIncidents, activityNames, false);
  }

  @Test
  void eachCaseHasExactlyOneStatus() {
    StatisticsReport report = aggregate(query(Set.of()));

    assertThat(report.totals()).isEqualTo(new Counts(5, 2, 1, 1, 1));
    assertThat(report.perDay()).extracting(d -> d.counts().started()).containsExactly(2, 3);
    assertThat(report.perService())
        .extracting(s -> s.name() + "=" + s.counts().started())
        .containsExactly("Business=2", "Vehicle registration=3");
  }

  @Test
  void subProcessStepsAndFailuresCountUnderTheCase() {
    StatisticsReport report = aggregate(query(Set.of()));

    assertThat(report.taskStats())
        .extracting(t -> t.id() + " done=" + t.completed() + " waiting=" + t.waiting())
        .containsExactlyInAnyOrder(
            "business:Task_Check done=1 waiting=0",
            "vehicle:Task_Review done=1 waiting=1",
            "vehicle:ReceiveTask_OwnerConfirmation done=0 waiting=1");
    assertThat(report.taskStats())
        .filteredOn(t -> t.id().equals("vehicle:Task_Review"))
        .extracting(StatisticsReport.TaskStats::avgDurationMs)
        .containsExactly(1000L);
    assertThat(report.failures()).hasSize(1);
    assertThat(report.failures().get(0).processInstanceId()).isEqualTo("p3");
    assertThat(report.failures().get(0).businessKey()).isEqualTo("CN-p3");
    assertThat(report.failures().get(0).task()).isEqualTo("Call the registry");
    assertThat(report.failures().get(0).serviceName()).isEqualTo("Vehicle registration");
    assertThat(report.failures().get(0).time()).isEqualTo("2026-10-01T10:00:00.000+0000");
  }

  @Test
  void theTaskFilterOffersTheHumanStepsOnly() {
    StatisticsReport report = aggregate(query(Set.of()));

    assertThat(report.tasks())
        .extracting(StatisticsReport.TaskOption::id)
        .containsExactlyInAnyOrder(
            "business:Task_Check", "vehicle:Task_Review", "vehicle:ReceiveTask_OwnerConfirmation");
  }

  @Test
  void taskFilterKeepsOnlyCasesThatReachedTheTaskButNotTheTaskList() {
    StatisticsReport report = aggregate(query(Set.of("vehicle:Task_Review")));

    assertThat(report.totals()).isEqualTo(new Counts(2, 1, 1, 0, 0));
    assertThat(report.tasks()).hasSize(3);
    assertThat(report.failures()).isEmpty();
  }

  @Test
  void outcomesComeFromTheEndEventAndStepAssignees() {
    List<CaseRow> rows =
        List.of(
            // Approved after a back-office review, the applicant corrected the form once.
            caseRow(
                "a",
                "vehicle",
                "2026-10-01T08:00:00Z",
                "completed",
                "EndEvent_Approved",
                "bart",
                4000L),
            // Rejected by the back office.
            caseRow(
                "r",
                "vehicle",
                "2026-10-01T08:00:00Z",
                "completed",
                "EndEvent_Rejected",
                "bart",
                2000L),
            // Completed with no back-office step at all.
            caseRow(
                "t",
                "vehicle",
                "2026-10-01T08:00:00Z",
                "completed",
                "EndEvent_Approved",
                "bart",
                1000L),
            // Waiting in the back-office queue, unclaimed.
            caseRow("w", "vehicle", "2026-10-01T08:00:00Z", "running", null, "bart", null));
    List<StepRow> stepRows =
        List.of(
            userStep("a", "Task_Submit", "bart", true),
            userStep("a", "Task_Submit", "bart", true),
            userStep("a", "Task_Review", "homer", true),
            userStep("r", "Task_Submit", "bart", true),
            userStep("r", "Task_Review", "homer", true),
            userStep("t", "Task_Submit", "bart", true),
            // A wait step is not back-office work.
            new StepRow(
                "t",
                "Task_WaitForPayment",
                "Pay",
                false,
                "completed",
                null,
                at("2026-10-01T09:00:00Z"),
                at("2026-10-01T09:30:00Z")),
            userStep("w", "Task_Submit", "bart", true),
            userStep("w", "Task_Review", null, false));

    StatisticsReport report =
        StatisticsAggregator.aggregate(
            query(Set.of()), definitions, rows, stepRows, List.of(), Map.of(), false);

    assertThat(report.outcomes()).isEqualTo(new Outcomes(2, 1, 1, 1, 3, (4000L + 2000 + 1000) / 3));
    assertThat(report.flow().backOffice()).isEqualTo(new PathCounts(1, 1, 1, 0, 0));
    assertThat(report.flow().direct()).isEqualTo(new PathCounts(1, 0, 0, 0, 0));
    assertThat(report.backOffice()).isEqualTo(new BackOffice(2, 1, 60000L, "2026-10-01T09:00:00Z"));
    assertThat(report.perDay().get(0).outcomes().approved()).isEqualTo(2);
  }

  @Test
  void dayBoundariesFollowTheCallersZone() {
    // 21:30 UTC on 30 Sep is 00:30 on 1 Oct in Tallinn; 21:30 UTC on 2 Oct is already 3 Oct.
    List<CaseRow> edge =
        List.of(
            caseRow("e1", "vehicle", "2026-09-30T21:30:00Z", "completed"),
            caseRow("e2", "vehicle", "2026-10-02T21:30:00Z", "completed"));

    StatisticsReport report =
        StatisticsAggregator.aggregate(
            query(Set.of()), definitions, edge, List.of(), List.of(), Map.of(), false);

    assertThat(report.totals().started()).isEqualTo(1);
    assertThat(report.perDay().get(0).counts().started()).isEqualTo(1);
  }
}
