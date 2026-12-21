package com.openregistry.backend.casehistory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * The backend's lasting record of one top-level case, built from the engine's case events: who
 * started which service, how it ended, the last applied event sequence and the final case data.
 */
@Entity
@Table(name = "case_history")
public class CaseHistory {

  public static final String RUNNING = "running";
  public static final String COMPLETED = "completed";
  public static final String CANCELLED = "cancelled";
  public static final String DELETED = "deleted";

  @Id private String processInstanceId;

  private String caseNumber;

  private String serviceKey;

  private String processDefinitionId;

  private String startedBy;

  private String caseLanguage;

  private String assistedBy;

  private String applicantCode;

  private String applicantName;

  @Column(nullable = false, length = 16)
  private String status;

  private String outcome;

  private Instant startedAt;

  private Instant endedAt;

  @Column(columnDefinition = "text")
  private String data;

  @Column(nullable = false)
  private long lastSeq;

  @Column(nullable = false)
  private Instant updatedAt;

  protected CaseHistory() {
    // JPA
  }

  CaseHistory(String processInstanceId, Instant firstEventAt) {
    this.processInstanceId = processInstanceId;
    this.status = RUNNING;
    this.startedAt = firstEventAt;
    this.data = "{}";
    this.lastSeq = 0;
    this.updatedAt = firstEventAt;
  }

  void start(String serviceKey, String processDefinitionId, String startedBy, Instant startedAt) {
    this.serviceKey = serviceKey;
    this.processDefinitionId = processDefinitionId;
    this.startedBy = startedBy;
    this.startedAt = startedAt;
  }

  void end(String status, String outcome, Instant endedAt) {
    this.status = status;
    this.outcome = outcome;
    this.endedAt = endedAt;
  }

  void replaceData(String data) {
    this.data = data;
  }

  void setCaseNumber(String caseNumber) {
    this.caseNumber = caseNumber;
  }

  void setCaseLanguage(String caseLanguage) {
    this.caseLanguage = caseLanguage;
  }

  /** Moves a case owned by a person without an account to the account they signed in with. */
  public void linkTo(String username) {
    if (startedBy != null && startedBy.startsWith("person:")) {
      this.startedBy = username;
    }
  }

  /** The owner of an assisted case replaces the account that started it. */
  void setStartedBy(String startedBy) {
    this.startedBy = startedBy;
  }

  void setAssistedBy(String assistedBy) {
    this.assistedBy = assistedBy;
  }

  void setApplicantCode(String applicantCode) {
    this.applicantCode = applicantCode;
  }

  void setApplicantName(String applicantName) {
    this.applicantName = applicantName;
  }

  void advance(long seq, Instant at) {
    this.lastSeq = seq;
    if (at.isAfter(updatedAt)) {
      this.updatedAt = at;
    }
  }

  /**
   * Turns the record into a tombstone: status {@code deleted} and nothing else of the case. The
   * caller removes the steps; the row stays so a late event for the case is dropped instead of
   * recreating it.
   */
  public void markDeleted(Instant at) {
    this.status = DELETED;
    this.serviceKey = null;
    this.processDefinitionId = null;
    this.startedBy = null;
    this.startedAt = null;
    this.caseNumber = null;
    this.caseLanguage = null;
    this.assistedBy = null;
    this.applicantCode = null;
    this.applicantName = null;
    this.outcome = null;
    this.data = null;
    this.endedAt = at;
    this.updatedAt = at;
  }

  public boolean isDeleted() {
    return DELETED.equals(status);
  }

  public String getProcessInstanceId() {
    return processInstanceId;
  }

  public String getCaseNumber() {
    return caseNumber;
  }

  public String getServiceKey() {
    return serviceKey;
  }

  public String getProcessDefinitionId() {
    return processDefinitionId;
  }

  public String getStartedBy() {
    return startedBy;
  }

  public String getAssistedBy() {
    return assistedBy;
  }

  public String getApplicantCode() {
    return applicantCode;
  }

  public String getApplicantName() {
    return applicantName;
  }

  public String getCaseLanguage() {
    return caseLanguage;
  }

  public String getStatus() {
    return status;
  }

  public String getOutcome() {
    return outcome;
  }

  public Instant getStartedAt() {
    return startedAt;
  }

  public Instant getEndedAt() {
    return endedAt;
  }

  /** The case data as JSON object text; {@code null} on a tombstone. */
  public String getData() {
    return data;
  }

  public long getLastSeq() {
    return lastSeq;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
