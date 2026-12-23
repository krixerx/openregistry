package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseEventBatch.CaseEvent;
import com.openregistry.backend.notifications.Notifications;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Applies one case's batch of engine events to its case history record in one transaction, under a
 * row lock on the record: duplicates are skipped, a gap applies nothing, a tombstone absorbs
 * everything.
 */
@Service
public class CaseHistoryIngest {

  private static final Logger log = LoggerFactory.getLogger(CaseHistoryIngest.class);

  private static final int COLUMN_LENGTH = 255;

  /** The step every service with a state fee waits in (docs/service-files.md, The payment step). */
  static final String PAYMENT_STEP = "Task_WaitForPayment";

  /** What a batch came to. */
  public sealed interface Result {}

  /** Applied, or all duplicates: {@code accepted} events changed the record. */
  public record Applied(int accepted, long lastSeq) implements Result {}

  /** The batch skips a sequence number; nothing was applied. */
  public record Gap(long expectedSeq) implements Result {}

  private final CaseHistoryRepository cases;
  private final CaseHistoryStepRepository steps;
  private final EntityManager entityManager;
  private final ObjectMapper json;
  private final Notifications notifications;
  private final ApplicationEventPublisher publisher;

  /** Published when a batch records an assisted start; handled after the batch commits. */
  public record AssistedCaseRecorded(String processInstanceId) {}

  /** Published when an unassigned task for a candidate group opens; handled after commit. */
  public record ReviewStepOpened(
      String processInstanceId, String stepId, String serviceKey, String candidateGroup) {}

  public CaseHistoryIngest(
      CaseHistoryRepository cases,
      CaseHistoryStepRepository steps,
      EntityManager entityManager,
      ObjectMapper json,
      Notifications notifications,
      ApplicationEventPublisher publisher) {
    this.publisher = publisher;
    this.cases = cases;
    this.steps = steps;
    this.entityManager = entityManager;
    this.json = json;
    this.notifications = notifications;
  }

  /** Expects a batch whose {@link CaseEventBatch#problem()} is empty. */
  @Transactional
  public Result apply(CaseEventBatch batch) {
    String id = clip(batch.processInstanceId());
    List<CaseEvent> events = batch.events();
    CaseHistory record = cases.lockById(id).orElse(null);
    long lastSeq = record == null ? 0 : record.getLastSeq();

    if (record != null && record.isDeleted()) {
      CaseEvent last = events.getLast();
      if (last.seq() > lastSeq) {
        record.advance(last.seq(), last.occurredAt());
      }
      return new Applied(0, record.getLastSeq());
    }

    List<CaseEvent> fresh = events.stream().filter(e -> e.seq() > lastSeq).toList();
    if (fresh.isEmpty()) {
      return new Applied(0, lastSeq);
    }
    for (int i = 0; i < fresh.size(); i++) {
      if (fresh.get(i).seq() != lastSeq + 1 + i) {
        return new Gap(lastSeq + 1);
      }
    }

    if (record == null) {
      record = new CaseHistory(id, fresh.getFirst().occurredAt());
      entityManager.persist(record);
      entityManager.flush();
    }
    ObjectNode data = readData(record);
    for (CaseEvent event : fresh) {
      applyEvent(record, data, event);
      record.advance(event.seq(), event.occurredAt());
    }
    record.replaceData(json.writeValueAsString(data));
    publisher.publishEvent(new CaseChanged(id));
    return new Applied(fresh.size(), record.getLastSeq());
  }

  private void applyEvent(CaseHistory record, ObjectNode data, CaseEvent event) {
    String id = record.getProcessInstanceId();
    String stepId = clip(event.stepId());
    switch (event.type()) {
      case CaseEventBatch.CASE_STARTED ->
          record.start(
              clip(event.serviceKey()),
              clip(event.processDefinitionId()),
              clip(event.startedBy()),
              event.occurredAt());
      case CaseEventBatch.DATA_CHANGED -> {
        JsonNode value =
            event.value() == null ? JsonNodeFactory.instance.nullNode() : event.value();
        data.set(event.name(), value);
        if ("caseNumber".equals(event.name())) {
          record.setCaseNumber(clip(scalar(value)));
        } else if ("caseLanguage".equals(event.name())) {
          record.setCaseLanguage(clip(scalar(value)));
        } else if ("onBehalfOf".equals(event.name()) && scalar(value) != null) {
          record.setStartedBy(clip(scalar(value)));
          publisher.publishEvent(new AssistedCaseRecorded(id));
        } else if ("assistedBy".equals(event.name())) {
          record.setAssistedBy(clip(scalar(value)));
        } else if ("applicantCode".equals(event.name())) {
          record.setApplicantCode(clip(scalar(value)));
          publisher.publishEvent(new AssistedCaseRecorded(id));
        }
      }
      case CaseEventBatch.CASE_NAMED -> record.setApplicantName(clip(event.name().trim()));
      case CaseEventBatch.STEP_OPENED -> {
        if (steps.findByProcessInstanceIdAndStepId(id, stepId).isPresent()) {
          log.warn("Case {} event {}: step already open, skipped.", id, event.seq());
          return;
        }
        steps.save(
            new CaseHistoryStep(
                id,
                steps.countByProcessInstanceId(id),
                stepId,
                event.kind(),
                clip(event.taskKey()),
                clip(event.name()),
                clip(event.formRef()),
                clip(event.candidateGroup()),
                clip(event.assignee()),
                event.occurredAt()));
        if (returnsToApplicant(record, data, event)) {
          notifications.add(id, Notifications.SENT_BACK, stepId);
        } else if ("wait".equals(event.kind()) && PAYMENT_STEP.equals(event.taskKey())) {
          notifications.add(id, Notifications.PAYMENT_DUE, stepId);
        }
        if ("user".equals(event.kind())
            && event.candidateGroup() != null
            && event.assignee() == null) {
          publisher.publishEvent(
              new ReviewStepOpened(id, stepId, record.getServiceKey(), event.candidateGroup()));
        }
      }
      case CaseEventBatch.STEP_ASSIGNED ->
          step(id, stepId, event)
              .ifPresent(s -> s.assign(clip(event.assignee()), event.occurredAt()));
      case CaseEventBatch.STEP_COMPLETED ->
          step(id, stepId, event)
              .ifPresent(
                  s -> {
                    s.complete(
                        clip(event.assignee()),
                        clip(event.completedBy()),
                        clip(event.outcome()),
                        event.occurredAt());
                    notifications.stepEnded(id, stepId);
                  });
      case CaseEventBatch.STEP_CANCELLED ->
          step(id, stepId, event)
              .ifPresent(
                  s -> {
                    s.cancel(event.occurredAt());
                    notifications.stepEnded(id, stepId);
                  });
      case CaseEventBatch.CASE_ENDED ->
          record.end(
              event.status(),
              CaseHistory.COMPLETED.equals(event.status()) ? clip(event.endActivityId()) : null,
              event.occurredAt());
      default -> throw new IllegalArgumentException("Unknown case event type");
    }
  }

  /** Judged on the data as it stood when the step opened; submitting the form clears the reason. */
  private static boolean returnsToApplicant(CaseHistory record, ObjectNode data, CaseEvent event) {
    return "user".equals(event.kind())
        && event.assignee() != null
        && clip(event.assignee()).equals(record.getStartedBy())
        && CaseHistoryReader.text(data.get("sendBackReason")) != null;
  }

  /**
   * An event for a step the record does not hold is skipped with a warning rather than refused: a
   * refusal would make the engine resend it forever and stop the whole case.
   */
  private Optional<CaseHistoryStep> step(String id, String stepId, CaseEvent event) {
    Optional<CaseHistoryStep> step = steps.findByProcessInstanceIdAndStepId(id, stepId);
    if (step.isEmpty()) {
      log.warn("Case {} event {} ({}): unknown step, skipped.", id, event.seq(), event.type());
    }
    return step;
  }

  private ObjectNode readData(CaseHistory record) {
    if (record.getData() != null && json.readTree(record.getData()) instanceof ObjectNode node) {
      return node;
    }
    return JsonNodeFactory.instance.objectNode();
  }

  /**
   * Cuts a value to its 255-character column; a variable's full value stays in the case data. A
   * longer one would fail the insert, and the engine would resend the batch forever.
   */
  static String clip(String value) {
    return value == null || value.length() <= COLUMN_LENGTH
        ? value
        : value.substring(0, COLUMN_LENGTH);
  }

  private static String scalar(JsonNode value) {
    return value.isValueNode() && !value.isNull() ? value.asString() : null;
  }
}
