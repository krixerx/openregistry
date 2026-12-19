package com.openregistry.backend.casehistory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One human step of a case: a user task instance or a receive task (wait) instance, keyed by the
 * engine's task or activity instance id, so a repeated task is a new step.
 */
@Entity
@Table(name = "case_history_step")
public class CaseHistoryStep {

  public static final String OPEN = "open";
  public static final String COMPLETED = "completed";
  public static final String CANCELLED = "cancelled";

  @Id
  @Column(length = 36)
  private String id;

  @Column(nullable = false)
  private String processInstanceId;

  @Column(nullable = false)
  private int position;

  @Column(nullable = false, unique = true)
  private String stepId;

  @Column(nullable = false, length = 16)
  private String kind;

  private String taskKey;

  private String name;

  private String formRef;

  @Column(nullable = false, length = 16)
  private String status;

  private String assignee;

  private String candidateGroup;

  @Column(nullable = false)
  private Instant createdAt;

  private Instant assignedAt;

  private Instant endedAt;

  private String outcome;

  /**
   * Who completed the step; differs from the assignee when a civil servant fills an owner's task.
   */
  private String completedBy;

  protected CaseHistoryStep() {
    // JPA
  }

  CaseHistoryStep(
      String processInstanceId,
      int position,
      String stepId,
      String kind,
      String taskKey,
      String name,
      String formRef,
      String candidateGroup,
      String assignee,
      Instant createdAt) {
    this.id = UUID.randomUUID().toString();
    this.processInstanceId = processInstanceId;
    this.position = position;
    this.stepId = stepId;
    this.kind = kind;
    this.taskKey = taskKey;
    this.name = name;
    this.formRef = formRef;
    this.candidateGroup = candidateGroup;
    this.status = OPEN;
    this.createdAt = createdAt;
    assign(assignee, createdAt);
  }

  void assign(String assignee, Instant at) {
    this.assignee = assignee;
    this.assignedAt = assignee == null ? null : at;
  }

  void complete(String assignee, String completedBy, String outcome, Instant at) {
    if (assignee != null && !assignee.equals(this.assignee)) {
      assign(assignee, at);
    }
    this.completedBy = completedBy == null ? this.assignee : completedBy;
    this.status = COMPLETED;
    this.outcome = outcome;
    this.endedAt = at;
  }

  void cancel(Instant at) {
    this.status = CANCELLED;
    this.endedAt = at;
  }

  public String getId() {
    return id;
  }

  public String getProcessInstanceId() {
    return processInstanceId;
  }

  public int getPosition() {
    return position;
  }

  public String getStepId() {
    return stepId;
  }

  public String getKind() {
    return kind;
  }

  public String getTaskKey() {
    return taskKey;
  }

  public String getName() {
    return name;
  }

  public String getFormRef() {
    return formRef;
  }

  public String getStatus() {
    return status;
  }

  public String getAssignee() {
    return assignee;
  }

  public String getCandidateGroup() {
    return candidateGroup;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getAssignedAt() {
    return assignedAt;
  }

  public Instant getEndedAt() {
    return endedAt;
  }

  public String getOutcome() {
    return outcome;
  }

  public String getCompletedBy() {
    return completedBy;
  }
}
