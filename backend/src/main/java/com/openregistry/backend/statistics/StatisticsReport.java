package com.openregistry.backend.statistics;

import java.time.LocalDate;
import java.util.List;

/**
 * What the statistics page shows (docs/statistics.md). Only the failure list names single cases.
 */
public record StatisticsReport(
    LocalDate from,
    LocalDate to,
    String zone,
    boolean truncated,
    Counts totals,
    Outcomes outcomes,
    List<Option> services,
    List<TaskOption> tasks,
    List<ServiceCounts> perService,
    List<DayCounts> perDay,
    Flow flow,
    BackOffice backOffice,
    List<TaskStats> taskStats,
    List<Failure> failures) {

  /** The four statuses add up to {@code started}. */
  public record Counts(int started, int completed, int inProgress, int failed, int cancelled) {}

  /**
   * {@code touchless} cases never had a back-office task; {@code returned} ones sent the applicant
   * back to a task.
   */
  public record Outcomes(
      int approved,
      int rejected,
      int returned,
      int touchless,
      int reachedBackOffice,
      Long avgLeadTimeMs) {}

  public record PathCounts(int approved, int rejected, int inProgress, int failed, int cancelled) {}

  public record Flow(PathCounts backOffice, PathCounts direct) {}

  /** Without figures per person. */
  public record BackOffice(int done, int waiting, Long avgTaskMs, String oldestWaitingSince) {}

  public record Option(String key, String name) {}

  /** {@code id} is {@code <processDefinitionKey>:<activityId>}. */
  public record TaskOption(String id, String serviceKey, String name) {}

  public record ServiceCounts(String key, String name, Counts counts, Outcomes outcomes) {}

  public record DayCounts(LocalDate date, Counts counts, Outcomes outcomes) {}

  public record TaskStats(
      String id, String serviceKey, String name, int completed, int waiting, Long avgDurationMs) {}

  public record Failure(
      String time,
      String serviceKey,
      String serviceName,
      String processInstanceId,
      String businessKey,
      String task,
      String type,
      String message) {}
}
