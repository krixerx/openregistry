package com.openregistry.backend.casehistory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * One case's batch of case events as the engine posts it (the "Case event contract" in the
 * backend-case-history change's handoffs.md).
 */
public record CaseEventBatch(String processInstanceId, List<CaseEvent> events) {

  public static final String CASE_STARTED = "case-started";
  public static final String DATA_CHANGED = "data-changed";
  public static final String STEP_OPENED = "step-opened";
  public static final String STEP_ASSIGNED = "step-assigned";
  public static final String STEP_COMPLETED = "step-completed";
  public static final String STEP_CANCELLED = "step-cancelled";
  public static final String CASE_ENDED = "case-ended";
  public static final String CASE_NAMED = "case-named";

  private static final Set<String> STEP_EVENTS =
      Set.of(STEP_OPENED, STEP_ASSIGNED, STEP_COMPLETED, STEP_CANCELLED);
  private static final Set<String> TYPES =
      Set.of(
          CASE_STARTED,
          DATA_CHANGED,
          STEP_OPENED,
          STEP_ASSIGNED,
          STEP_COMPLETED,
          STEP_CANCELLED,
          CASE_ENDED,
          CASE_NAMED);
  private static final Set<String> KINDS = Set.of("user", "wait");
  private static final Set<String> END_STATUSES =
      Set.of(CaseHistory.COMPLETED, CaseHistory.CANCELLED);

  /** One event; which fields are set depends on {@link #type()}. */
  public record CaseEvent(
      String eventId,
      Long seq,
      Instant occurredAt,
      String type,
      String serviceKey,
      String processDefinitionId,
      String startedBy,
      String businessKey,
      String name,
      JsonNode value,
      String stepId,
      String kind,
      String taskKey,
      String formRef,
      String candidateGroup,
      String assignee,
      String outcome,
      String status,
      String endActivityId,
      String reason,
      String completedBy) {

    /** An event without {@code completedBy}, which only a completed step carries. */
    public CaseEvent(
        String eventId,
        Long seq,
        Instant occurredAt,
        String type,
        String serviceKey,
        String processDefinitionId,
        String startedBy,
        String businessKey,
        String name,
        JsonNode value,
        String stepId,
        String kind,
        String taskKey,
        String formRef,
        String candidateGroup,
        String assignee,
        String outcome,
        String status,
        String endActivityId,
        String reason) {
      this(
          eventId,
          seq,
          occurredAt,
          type,
          serviceKey,
          processDefinitionId,
          startedBy,
          businessKey,
          name,
          value,
          stepId,
          kind,
          taskKey,
          formRef,
          candidateGroup,
          assignee,
          outcome,
          status,
          endActivityId,
          reason,
          null);
    }
  }

  /** Why the batch is malformed, or empty when every event can be applied as it stands. */
  public Optional<String> problem() {
    if (isBlank(processInstanceId)) {
      return Optional.of("processInstanceId is required.");
    }
    if (events == null || events.isEmpty()) {
      return Optional.of("events must not be empty.");
    }
    long previous = 0;
    for (CaseEvent event : events) {
      if (event == null || event.seq() == null || event.seq() < 1) {
        return Optional.of("Every event needs a seq of 1 or more.");
      }
      if (event.seq() <= previous) {
        return Optional.of("Events must be in ascending seq.");
      }
      previous = event.seq();
      Optional<String> invalid = invalid(event);
      if (invalid.isPresent()) {
        return Optional.of("Event seq " + event.seq() + ": " + invalid.get());
      }
    }
    return Optional.empty();
  }

  private static Optional<String> invalid(CaseEvent event) {
    if (event.occurredAt() == null) {
      return Optional.of("occurredAt is required.");
    }
    if (event.type() == null || !TYPES.contains(event.type())) {
      return Optional.of("unknown type.");
    }
    if (STEP_EVENTS.contains(event.type()) && isBlank(event.stepId())) {
      return Optional.of("stepId is required.");
    }
    if (STEP_OPENED.equals(event.type()) && !KINDS.contains(event.kind())) {
      return Optional.of("kind must be user or wait.");
    }
    if ((DATA_CHANGED.equals(event.type()) || CASE_NAMED.equals(event.type()))
        && isBlank(event.name())) {
      return Optional.of("name is required.");
    }
    if (CASE_ENDED.equals(event.type()) && !END_STATUSES.contains(event.status())) {
      return Optional.of("status must be completed or cancelled.");
    }
    return Optional.empty();
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
