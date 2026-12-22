package com.openregistry.backend.casehistory;

import com.openregistry.backend.persons.Person;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The JSON shapes of the case history read API (the "Case history read API" entry in the
 * backend-case-history change's handoffs.md), which the SPA, the mobile app and MCP are built on.
 */
public final class CaseViews {

  private CaseViews() {}

  public record CaseStepView(
      String stepId,
      int position,
      String kind,
      String taskKey,
      String name,
      String formRef,
      String status,
      String assignee,
      String candidateGroup,
      Instant createdAt,
      Instant assignedAt,
      Instant endedAt,
      String outcome,
      String completedBy) {

    static CaseStepView of(CaseHistoryStep s) {
      return new CaseStepView(
          s.getStepId(),
          s.getPosition(),
          s.getKind(),
          s.getTaskKey(),
          s.getName(),
          s.getFormRef(),
          s.getStatus(),
          s.getAssignee(),
          s.getCandidateGroup(),
          s.getCreatedAt(),
          s.getAssignedAt(),
          s.getEndedAt(),
          s.getOutcome(),
          s.getCompletedBy());
    }
  }

  public record CaseSummary(
      String processInstanceId,
      String caseNumber,
      String serviceKey,
      String processDefinitionId,
      String startedBy,
      String status,
      String outcome,
      Instant startedAt,
      Instant endedAt,
      CaseStepView openStep,
      @Schema(description = "How many distinct tasks of the case are done.") int stepsDone,
      String sendBackReason,
      String applicantName,
      String assistedBy,
      @Schema(
              implementation = Person.Contact[].class,
              description =
                  "The contacts of the person an official started the case for, as the"
                      + " person registry gave them; null for a case the person started.")
          JsonNode ownerContacts) {}

  public record CaseHistoryView(
      String processInstanceId,
      String caseNumber,
      String serviceKey,
      String processDefinitionId,
      String startedBy,
      String status,
      String outcome,
      Instant startedAt,
      Instant endedAt,
      CaseStepView openStep,
      @Schema(description = "How many distinct tasks of the case are done.") int stepsDone,
      String sendBackReason,
      String applicantName,
      String assistedBy,
      @Schema(
              implementation = Person.Contact[].class,
              description =
                  "The contacts of the person an official started the case for, as the"
                      + " person registry gave them; null for a case the person started.")
          JsonNode ownerContacts,
      String caseLanguage,
      @Schema(
              description =
                  "The data recorded on the case so far, by variable name; which names a service"
                      + " records comes from its spec.",
              additionalProperties = Schema.AdditionalPropertiesValue.TRUE)
          ObjectNode data,
      List<CaseStepView> steps) {}

  public record CasePage(List<CaseSummary> items, long total, int page, int size) {}
}
