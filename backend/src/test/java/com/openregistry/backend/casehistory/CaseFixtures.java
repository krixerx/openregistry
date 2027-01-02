package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseEventBatch.CaseEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes case history records through the real ingest. Step ids start with the case id, because
 * tests share one database.
 */
public final class CaseFixtures {

  private final CaseHistoryIngest caseHistoryIngest;
  private final ObjectMapper objectMapper;

  public CaseFixtures(CaseHistoryIngest caseHistoryIngest, ObjectMapper objectMapper) {
    this.caseHistoryIngest = caseHistoryIngest;
    this.objectMapper = objectMapper;
  }

  public Case start(String processInstanceId, String serviceKey, String starter, Instant at) {
    return new Case(processInstanceId, at)
        .event("case-started", e -> e.service(serviceKey, starter));
  }

  public final class Case {
    private final String pi;
    private final List<CaseEvent> events = new ArrayList<>();
    private Instant now;
    private boolean engineTaskIds;

    private Case(String pi, Instant at) {
      this.pi = pi;
      this.now = at;
    }

    public Case at(Instant at) {
      this.now = at;
      return this;
    }

    /** Uses the given step ids from here on, without the prefix. */
    public Case engineTaskIds() {
      this.engineTaskIds = true;
      return this;
    }

    public Case data(String name, String valueJson) {
      return event("data-changed", e -> e.data(name, valueJson));
    }

    public Case named(String applicantName) {
      return event(
          "case-named",
          e -> {
            e.name = applicantName;
            return e;
          });
    }

    public Case openUser(String stepId, String taskKey, String formRef, String group, String who) {
      return event("step-opened", e -> e.step(stepId).opened("user", taskKey, formRef, group, who));
    }

    public Case openWait(String stepId, String taskKey) {
      return event("step-opened", e -> e.step(stepId).opened("wait", taskKey, null, null, null));
    }

    public Case assign(String stepId, String who) {
      return event("step-assigned", e -> e.step(stepId).assignee(who));
    }

    public Case complete(String stepId, String who, String outcome) {
      return event("step-completed", e -> e.step(stepId).assignee(who).outcome(outcome));
    }

    /** As when a civil servant fills the task of an owner. */
    public Case completeAs(String stepId, String assignee, String completedBy, String outcome) {
      return event(
          "step-completed",
          e -> {
            e.step(stepId).assignee(assignee).outcome(outcome);
            e.completedBy = completedBy;
            return e;
          });
    }

    public Case cancel(String stepId) {
      return event("step-cancelled", e -> e.step(stepId));
    }

    public Case end(String status, String endActivityId) {
      return event("case-ended", e -> e.ended(status, endActivityId));
    }

    public String stepId(String stepId) {
      return engineTaskIds ? stepId : pi + "/" + stepId;
    }

    public String apply() {
      CaseHistoryIngest.Result result =
          caseHistoryIngest.apply(new CaseEventBatch(pi, List.copyOf(events)));
      if (!(result instanceof CaseHistoryIngest.Applied)) {
        throw new IllegalStateException("Fixture batch not applied: " + result);
      }
      return pi;
    }

    private Case event(String type, java.util.function.UnaryOperator<Fields> fill) {
      Fields f = fill.apply(new Fields());
      events.add(
          new CaseEvent(
              UUID.randomUUID().toString(),
              (long) events.size() + 1,
              now,
              type,
              f.serviceKey,
              f.serviceKey == null ? null : f.serviceKey + ":1:def",
              f.startedBy,
              null,
              f.name,
              f.value,
              f.stepId,
              f.kind,
              f.taskKey,
              f.formRef,
              f.candidateGroup,
              f.assignee,
              f.outcome,
              f.status,
              f.endActivityId,
              null,
              f.completedBy));
      return this;
    }

    private final class Fields {
      String serviceKey;
      String startedBy;
      String name;
      tools.jackson.databind.JsonNode value;
      String stepId;
      String kind;
      String taskKey;
      String formRef;
      String candidateGroup;
      String assignee;
      String outcome;
      String status;
      String endActivityId;
      String completedBy;

      Fields service(String key, String starter) {
        serviceKey = key;
        startedBy = starter;
        return this;
      }

      Fields data(String variable, String valueJson) {
        name = variable;
        value = objectMapper.readTree(valueJson);
        return this;
      }

      Fields step(String id) {
        stepId = stepId(id);
        return this;
      }

      Fields opened(String k, String key, String form, String group, String who) {
        kind = k;
        taskKey = key;
        name = key + " name";
        formRef = form;
        candidateGroup = group;
        assignee = who;
        return this;
      }

      Fields assignee(String who) {
        assignee = who;
        return this;
      }

      Fields outcome(String decision) {
        outcome = decision;
        return this;
      }

      Fields ended(String s, String endActivity) {
        status = s;
        endActivityId = endActivity;
        return this;
      }
    }
  }
}
