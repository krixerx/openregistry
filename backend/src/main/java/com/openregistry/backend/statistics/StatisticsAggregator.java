package com.openregistry.backend.statistics;

import com.openregistry.backend.statistics.StatisticsReport.BackOffice;
import com.openregistry.backend.statistics.StatisticsReport.Counts;
import com.openregistry.backend.statistics.StatisticsReport.DayCounts;
import com.openregistry.backend.statistics.StatisticsReport.Failure;
import com.openregistry.backend.statistics.StatisticsReport.Flow;
import com.openregistry.backend.statistics.StatisticsReport.Option;
import com.openregistry.backend.statistics.StatisticsReport.Outcomes;
import com.openregistry.backend.statistics.StatisticsReport.PathCounts;
import com.openregistry.backend.statistics.StatisticsReport.ServiceCounts;
import com.openregistry.backend.statistics.StatisticsReport.TaskOption;
import com.openregistry.backend.statistics.StatisticsReport.TaskStats;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Turns case history records and the engine's open incidents into a {@link StatisticsReport}. Kept
 * free of I/O so the counting rules can be tested against hand-written rows.
 *
 * <p>Counting rules, applied in this order to every case started in the range: completed,
 * cancelled, failed (still running with an open incident), otherwise in progress. A case that
 * failed, was retried and then completed is therefore completed. Steps of called sub-processes are
 * already part of their case's record, so a sub-process never counts as a service of its own; an
 * incident in one has a propagated copy on the case's own instance.
 *
 * <p>A completed case is rejected when the end event it reached has {@code reject} in its id (the
 * spec convention, e.g. {@code EndEvent_Rejected}), otherwise approved. A user step assigned to the
 * case's starter is the applicant's; any other user step is back-office work. Only human steps
 * (user tasks and waits) are recorded, so only they appear as tasks.
 */
final class StatisticsAggregator {

  private static final String REJECTED_MARKER = "reject";

  /** The engine REST date format, e.g. {@code 2026-10-02T09:15:00.000+0000}. */
  static final DateTimeFormatter ENGINE_DATE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ");

  static final int MAX_FAILURES = 100;
  private static final int MAX_MESSAGE_LENGTH = 300;

  private enum Status {
    COMPLETED,
    IN_PROGRESS,
    FAILED,
    CANCELLED
  }

  /** One case of the range, from its case history record. */
  record CaseRow(
      String id,
      String serviceKey,
      String caseNumber,
      String startedBy,
      String status,
      String outcome,
      Instant startedAt,
      Instant endedAt) {}

  /** One human step of a case. */
  record StepRow(
      String caseId,
      String taskKey,
      String name,
      boolean userStep,
      String status,
      String assignee,
      Instant createdAt,
      Instant endedAt) {

    String taskId(String serviceKey) {
      return serviceKey + ":" + taskKey;
    }

    boolean open() {
      return "open".equals(status);
    }

    boolean completed() {
      return "completed".equals(status);
    }

    Long ms() {
      return createdAt == null || endedAt == null
          ? null
          : Duration.between(createdAt, endedAt).toMillis();
    }
  }

  /** Per-case facts beyond the status, derived from the case's steps. */
  private record CaseFacts(
      Status status, boolean rejected, boolean returned, boolean backOffice, Long leadMs) {}

  private StatisticsAggregator() {}

  /**
   * {@code incidentRows} are the engine's runtime {@code /incident} rows; {@code activityNames}
   * names an incident's activity by {@code <processDefinitionId>:<activityId>}.
   */
  static StatisticsReport aggregate(
      StatisticsQuery query,
      List<JsonNode> definitions,
      List<CaseRow> caseRows,
      List<StepRow> stepRows,
      List<JsonNode> incidentRows,
      Map<String, String> activityNames,
      boolean truncated) {
    Map<String, String> serviceNames = new LinkedHashMap<>();
    for (JsonNode def : definitions) {
      String key = text(def, "key");
      if (key != null) {
        serviceNames.put(key, firstNonBlank(text(def, "name"), key));
      }
    }

    Map<String, CaseRow> instances = new LinkedHashMap<>();
    Map<String, LocalDate> startDays = new HashMap<>();
    for (CaseRow row : caseRows) {
      if (row.startedAt() == null) continue;
      LocalDate day = row.startedAt().atZone(query.zone()).toLocalDate();
      if (day.isBefore(query.from()) || day.isAfter(query.to())) continue;
      instances.put(row.id(), row);
      startDays.put(row.id(), day);
    }

    Map<String, List<StepRow>> stepsByCase = new LinkedHashMap<>();
    for (StepRow step : stepRows) {
      if (instances.containsKey(step.caseId())) {
        stepsByCase.computeIfAbsent(step.caseId(), c -> new ArrayList<>()).add(step);
      }
    }

    // Task options come from the service-filtered set, before the task filter narrows it, so
    // picking one task does not make the others disappear from the list.
    Map<String, TaskOption> taskOptions = new LinkedHashMap<>();
    for (CaseRow instance : instances.values()) {
      for (StepRow step : stepsByCase.getOrDefault(instance.id(), List.of())) {
        String taskId = step.taskId(instance.serviceKey());
        taskOptions.putIfAbsent(
            taskId, new TaskOption(taskId, instance.serviceKey(), taskName(step)));
      }
    }

    List<CaseRow> selected = new ArrayList<>();
    for (CaseRow instance : instances.values()) {
      if (query.tasks().isEmpty()
          || stepsByCase.getOrDefault(instance.id(), List.of()).stream()
              .anyMatch(s -> query.tasks().contains(s.taskId(instance.serviceKey())))) {
        selected.add(instance);
      }
    }

    Set<String> openIncidentCases = new HashSet<>();
    for (JsonNode incident : incidentRows) {
      openIncidentCases.add(text(incident, "processInstanceId"));
    }

    Map<String, Status> statuses = new LinkedHashMap<>();
    CountBuilder totals = new CountBuilder();
    Map<String, CountBuilder> perService = new LinkedHashMap<>();
    Map<LocalDate, CountBuilder> perDay = new LinkedHashMap<>();
    for (LocalDate d = query.from(); !d.isAfter(query.to()); d = d.plusDays(1)) {
      perDay.put(d, new CountBuilder());
    }
    PathBuilder backOfficePath = new PathBuilder();
    PathBuilder directPath = new PathBuilder();
    for (CaseRow instance : selected) {
      List<StepRow> steps = stepsByCase.getOrDefault(instance.id(), List.of());
      CaseFacts facts = factsOf(instance, steps, statusOf(instance, openIncidentCases));
      statuses.put(instance.id(), facts.status());
      totals.add(facts);
      perService.computeIfAbsent(instance.serviceKey(), k -> new CountBuilder()).add(facts);
      perDay.get(startDays.get(instance.id())).add(facts);
      (facts.backOffice() ? backOfficePath : directPath).add(facts);
    }

    Map<String, TaskAccumulator> tasks = new LinkedHashMap<>();
    TaskAccumulator backOffice = new TaskAccumulator(null, null, null);
    for (CaseRow instance : selected) {
      for (StepRow step : stepsByCase.getOrDefault(instance.id(), List.of())) {
        tasks
            .computeIfAbsent(
                step.taskId(instance.serviceKey()),
                id -> new TaskAccumulator(id, instance.serviceKey(), taskName(step)))
            .add(step);
        if (isBackOffice(step, instance)) {
          backOffice.add(step);
        }
      }
    }

    Map<String, JsonNode> incidentsById = new HashMap<>();
    for (JsonNode incident : incidentRows) {
      incidentsById.put(text(incident, "id"), incident);
    }
    List<Failure> failures = new ArrayList<>();
    Set<String> listed = new HashSet<>();
    for (JsonNode copy : incidentRows) {
      String caseId = text(copy, "processInstanceId");
      if (statuses.get(caseId) != Status.FAILED) continue;
      // A failure in a sub-process leaves a copy on every parent execution; the root cause says
      // where it actually went wrong, and is listed once per case.
      String rootCauseId = firstNonBlank(text(copy, "rootCauseIncidentId"), text(copy, "id"));
      if (!listed.add(caseId + "/" + rootCauseId)) continue;
      JsonNode cause = incidentsById.getOrDefault(rootCauseId, copy);
      CaseRow instance = instances.get(caseId);
      String activityId = text(cause, "activityId");
      failures.add(
          new Failure(
              text(cause, "incidentTimestamp"),
              instance.serviceKey(),
              serviceName(serviceNames, instance.serviceKey()),
              instance.id(),
              instance.caseNumber(),
              firstNonBlank(
                  activityNames.get(text(cause, "processDefinitionId") + ":" + activityId),
                  activityId),
              text(cause, "incidentType"),
              shorten(text(cause, "incidentMessage"))));
    }
    failures.sort(
        Comparator.comparing((Failure f) -> f.time() == null ? OffsetDateTime.MIN : parse(f.time()))
            .reversed());

    List<Option> serviceOptions =
        serviceNames.entrySet().stream()
            .map(e -> new Option(e.getKey(), e.getValue()))
            .sorted(Comparator.comparing(Option::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    List<TaskOption> taskOptionList =
        taskOptions.values().stream()
            .sorted(
                Comparator.comparing(
                        (TaskOption t) -> serviceName(serviceNames, t.serviceKey()),
                        String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(TaskOption::name, String.CASE_INSENSITIVE_ORDER))
            .toList();

    return new StatisticsReport(
        query.from(),
        query.to(),
        query.zone().getId(),
        truncated,
        totals.build(),
        totals.outcomes(),
        serviceOptions,
        taskOptionList,
        perService.entrySet().stream()
            .map(
                e ->
                    new ServiceCounts(
                        e.getKey(),
                        serviceName(serviceNames, e.getKey()),
                        e.getValue().build(),
                        e.getValue().outcomes()))
            .sorted(Comparator.comparing(ServiceCounts::name, String.CASE_INSENSITIVE_ORDER))
            .toList(),
        perDay.entrySet().stream()
            .map(e -> new DayCounts(e.getKey(), e.getValue().build(), e.getValue().outcomes()))
            .toList(),
        new Flow(backOfficePath.build(), directPath.build()),
        backOffice.buildBackOffice(),
        tasks.values().stream()
            .map(TaskAccumulator::build)
            .sorted(
                Comparator.comparing(
                        (TaskStats t) -> serviceName(serviceNames, t.serviceKey()),
                        String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(TaskStats::name, String.CASE_INSENSITIVE_ORDER))
            .toList(),
        failures.stream().limit(MAX_FAILURES).toList());
  }

  private static Status statusOf(CaseRow instance, Set<String> openIncidentCases) {
    String state = instance.status() == null ? "" : instance.status();
    return switch (state) {
      case "completed" -> Status.COMPLETED;
      case "cancelled" -> Status.CANCELLED;
      default -> openIncidentCases.contains(instance.id()) ? Status.FAILED : Status.IN_PROGRESS;
    };
  }

  /**
   * A user step is the applicant's own when it is assigned to the user who started the case; every
   * other user step, assigned to someone else or still unclaimed, is back-office work.
   */
  private static boolean isBackOffice(StepRow step, CaseRow instance) {
    return step.userStep()
        && (step.assignee() == null || !step.assignee().equals(instance.startedBy()));
  }

  private static CaseFacts factsOf(CaseRow instance, List<StepRow> steps, Status status) {
    boolean backOffice = false;
    Map<String, Integer> applicantTaskRuns = new HashMap<>();
    for (StepRow step : steps) {
      if (isBackOffice(step, instance)) {
        backOffice = true;
      } else if (step.userStep()) {
        applicantTaskRuns.merge(step.taskKey(), 1, Integer::sum);
      }
    }
    boolean returned = applicantTaskRuns.values().stream().anyMatch(n -> n > 1);
    boolean completed = status == Status.COMPLETED;
    boolean rejected =
        completed
            && instance.outcome() != null
            && instance.outcome().toLowerCase(Locale.ROOT).contains(REJECTED_MARKER);
    Long leadMs =
        completed && instance.endedAt() != null
            ? Duration.between(instance.startedAt(), instance.endedAt()).toMillis()
            : null;
    return new CaseFacts(status, rejected, returned, backOffice, leadMs);
  }

  private static String taskName(StepRow step) {
    return firstNonBlank(step.name(), step.taskKey());
  }

  private static String serviceName(Map<String, String> names, String key) {
    return names.getOrDefault(key, key == null ? "" : key);
  }

  static OffsetDateTime parse(String engineDate) {
    return OffsetDateTime.parse(engineDate, ENGINE_DATE);
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isNull() || value.isMissingNode() ? null : value.asText();
  }

  private static String firstNonBlank(String a, String b) {
    return a != null && !a.isBlank() ? a : b;
  }

  private static String shorten(String message) {
    if (message == null || message.length() <= MAX_MESSAGE_LENGTH) return message;
    return message.substring(0, MAX_MESSAGE_LENGTH) + "…";
  }

  private static final class CountBuilder {
    private int completed;
    private int inProgress;
    private int failed;
    private int cancelled;
    private int rejected;
    private int returned;
    private int touchless;
    private int reachedBackOffice;
    private long leadMs;
    private int timed;

    void add(CaseFacts facts) {
      switch (facts.status()) {
        case COMPLETED -> completed++;
        case IN_PROGRESS -> inProgress++;
        case FAILED -> failed++;
        case CANCELLED -> cancelled++;
      }
      if (facts.rejected()) rejected++;
      if (facts.returned()) returned++;
      if (facts.backOffice()) {
        reachedBackOffice++;
      } else if (facts.status() == Status.COMPLETED) {
        touchless++;
      }
      if (facts.leadMs() != null) {
        leadMs += facts.leadMs();
        timed++;
      }
    }

    Counts build() {
      return new Counts(
          completed + inProgress + failed + cancelled, completed, inProgress, failed, cancelled);
    }

    Outcomes outcomes() {
      return new Outcomes(
          completed - rejected,
          rejected,
          returned,
          touchless,
          reachedBackOffice,
          timed == 0 ? null : leadMs / timed);
    }
  }

  private static final class PathBuilder {
    private int approved;
    private int rejected;
    private int inProgress;
    private int failed;
    private int cancelled;

    void add(CaseFacts facts) {
      switch (facts.status()) {
        case COMPLETED -> {
          if (facts.rejected()) rejected++;
          else approved++;
        }
        case IN_PROGRESS -> inProgress++;
        case FAILED -> failed++;
        case CANCELLED -> cancelled++;
      }
    }

    PathCounts build() {
      return new PathCounts(approved, rejected, inProgress, failed, cancelled);
    }
  }

  private static final class TaskAccumulator {
    private final String id;
    private final String serviceKey;
    private final String name;
    private int completed;
    private int waiting;
    private long totalMs;
    private int timed;
    private Instant oldestWaitingSince;

    TaskAccumulator(String id, String serviceKey, String name) {
      this.id = id;
      this.serviceKey = serviceKey;
      this.name = name;
    }

    void add(StepRow step) {
      if (step.open()) {
        waiting++;
        if (step.createdAt() != null
            && (oldestWaitingSince == null || step.createdAt().isBefore(oldestWaitingSince))) {
          oldestWaitingSince = step.createdAt();
        }
      } else if (step.completed()) {
        completed++;
        if (step.ms() != null) {
          totalMs += step.ms();
          timed++;
        }
      }
    }

    TaskStats build() {
      return new TaskStats(
          id, serviceKey, name, completed, waiting, timed == 0 ? null : totalMs / timed);
    }

    BackOffice buildBackOffice() {
      return new BackOffice(
          completed,
          waiting,
          timed == 0 ? null : totalMs / timed,
          oldestWaitingSince == null ? null : oldestWaitingSince.toString());
    }
  }
}
