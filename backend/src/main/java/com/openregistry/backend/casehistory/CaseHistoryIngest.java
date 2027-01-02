package com.openregistry.backend.casehistory;

import com.openregistry.backend.casehistory.CaseEventBatch.CaseEvent;
import com.openregistry.backend.notifications.Notifications;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
 * Applies a batch of engine events to its case in one transaction. Skips duplicates, applies
 * nothing after a gap, and ignores events of a deleted case.
 */
@Service
public class CaseHistoryIngest {

  private static final Logger log = LoggerFactory.getLogger(CaseHistoryIngest.class);

  private static final int COLUMN_LENGTH = 255;

  /** docs/service-files.md, "The payment step". */
  static final String PAYMENT_STEP = "Task_WaitForPayment";

  /** The engine sets it after the certificate is filed, and no form may write it. */
  static final String CERTIFICATE_DOCUMENT = "certificateDocumentId";

  private static final Set<String> OWNER_FACTS = Set.of("onBehalfOf", "applicantCode");

  public sealed interface Result {}

  /** {@code accepted} counts the events that changed the record. */
  public record Applied(int accepted, long lastSeq) implements Result {}

  /** Nothing was applied. */
  public record Gap(long expectedSeq) implements Result {}

  private final CaseHistoryRepository caseHistoryRepository;
  private final CaseHistoryStepRepository caseHistoryStepRepository;
  private final EntityManager entityManager;
  private final ObjectMapper objectMapper;
  private final Notifications notifications;
  private final ApplicationEventPublisher applicationEventPublisher;

  /** The batch told whose assisted case it is, and the case still belongs to the person. */
  public record AssistedCaseRecorded(String processInstanceId, String applicantCode) {}

  /** Handled after the batch commits. */
  public record ReviewStepOpened(
      String processInstanceId, String stepId, String serviceKey, String candidateGroup) {}

  public CaseHistoryIngest(
      CaseHistoryRepository caseHistoryRepository,
      CaseHistoryStepRepository caseHistoryStepRepository,
      EntityManager entityManager,
      ObjectMapper objectMapper,
      Notifications notifications,
      ApplicationEventPublisher applicationEventPublisher) {
    this.applicationEventPublisher = applicationEventPublisher;
    this.caseHistoryRepository = caseHistoryRepository;
    this.caseHistoryStepRepository = caseHistoryStepRepository;
    this.entityManager = entityManager;
    this.objectMapper = objectMapper;
    this.notifications = notifications;
  }

  @Transactional
  public Result apply(CaseEventBatch batch) {
    String id = clip(batch.processInstanceId());
    List<CaseEvent> events = batch.events();
    CaseHistory record = caseHistoryRepository.lockById(id).orElse(null);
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
    record.replaceData(objectMapper.writeValueAsString(data));
    if (record.getApplicantCode() != null
        && record.getStartedBy() != null
        && record.getStartedBy().startsWith("person:")
        && fresh.stream().anyMatch(e -> OWNER_FACTS.contains(Objects.toString(e.name(), "")))) {
      applicationEventPublisher.publishEvent(
          new AssistedCaseRecorded(id, record.getApplicantCode()));
    }
    applicationEventPublisher.publishEvent(new CaseChanged(id));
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
        } else if ("assistedBy".equals(event.name())) {
          record.setAssistedBy(clip(scalar(value)));
        } else if ("applicantCode".equals(event.name())) {
          record.setApplicantCode(clip(scalar(value)));
        } else if (CERTIFICATE_DOCUMENT.equals(event.name()) && scalar(value) != null) {
          notifications.add(id, Notifications.CERTIFICATE_ISSUED, clip(scalar(value)));
        }
      }
      case CaseEventBatch.CASE_NAMED -> record.setApplicantName(clip(event.name().trim()));
      case CaseEventBatch.STEP_OPENED -> {
        if (caseHistoryStepRepository.findByProcessInstanceIdAndStepId(id, stepId).isPresent()) {
          log.warn("Case {} event {}: step already open, skipped.", id, event.seq());
          return;
        }
        caseHistoryStepRepository.save(
            new CaseHistoryStep(
                id,
                caseHistoryStepRepository.countByProcessInstanceId(id),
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
          applicationEventPublisher.publishEvent(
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

  /** Uses the data from when the step opened, because submitting the form clears the reason. */
  private static boolean returnsToApplicant(CaseHistory record, ObjectNode data, CaseEvent event) {
    return "user".equals(event.kind())
        && event.assignee() != null
        && clip(event.assignee()).equals(record.getStartedBy())
        && CaseHistoryReader.text(data.get("sendBackReason")) != null;
  }

  /**
   * An unknown step is skipped: a refusal would make the engine resend it forever and stop the
   * whole case.
   */
  private Optional<CaseHistoryStep> step(String id, String stepId, CaseEvent event) {
    Optional<CaseHistoryStep> step =
        caseHistoryStepRepository.findByProcessInstanceIdAndStepId(id, stepId);
    if (step.isEmpty()) {
      log.warn("Case {} event {} ({}): unknown step, skipped.", id, event.seq(), event.type());
    }
    return step;
  }

  private ObjectNode readData(CaseHistory record) {
    if (record.getData() != null
        && objectMapper.readTree(record.getData()) instanceof ObjectNode node) {
      return node;
    }
    return JsonNodeFactory.instance.objectNode();
  }

  /** A longer value would fail the insert, and the engine would resend the batch forever. */
  static String clip(String value) {
    return value == null || value.length() <= COLUMN_LENGTH
        ? value
        : value.substring(0, COLUMN_LENGTH);
  }

  private static String scalar(JsonNode value) {
    return value.isValueNode() && !value.isNull() ? value.asString() : null;
  }
}
