package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openregistry.backend.casehistory.CaseEventBatch.CaseEvent;
import com.openregistry.backend.casehistory.CaseHistoryIngest.Applied;
import com.openregistry.backend.casehistory.CaseHistoryIngest.Gap;
import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The apply rules of the case event ingest, against the real schema on H2. */
@SpringBootTest
class CaseHistoryIngestTest {

  private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired CaseHistoryStepRepository caseHistoryStepRepository;
  @Autowired ObjectMapper objectMapper;
  @Autowired TransactionTemplate transactionTemplate;
  @MockitoBean EngineClient engineClient;

  private String pi;

  @BeforeEach
  void newCase() {
    pi = "pi-" + UUID.randomUUID();
  }

  @Test
  void caseStartedCreatesARunningRecord() {
    Applied result = (Applied) caseHistoryIngest.apply(batch(started(1)));

    assertThat(result).isEqualTo(new Applied(1, 1));
    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getServiceKey()).isEqualTo("vehicleRegistration");
    assertThat(record.getProcessDefinitionId()).isEqualTo("vehicleRegistration:3:abc");
    assertThat(record.getStartedBy()).isEqualTo("bart");
    assertThat(record.getStartedAt()).isEqualTo(T0);
    assertThat(record.getStatus()).isEqualTo(CaseHistory.RUNNING);
    assertThat(record.getEndedAt()).isNull();
    assertThat(record.getData()).isEqualTo("{}");
    assertThat(record.getLastSeq()).isEqualTo(1);
  }

  @Test
  void dataChangedMergesIntoDataAndMirrorsCaseNumberAndLanguage() {
    caseHistoryIngest.apply(
        batch(
            started(1),
            data(2, "plateNumber", "\"ABC123\""),
            data(3, "caseNumber", "\"VR-2026-000123\""),
            data(4, "caseLanguage", "\"es\""),
            data(5, "plateNumber", "\"ABC124\""),
            data(6, "owner", "{\"firstName\":\"Bart\",\"age\":10}"),
            data(7, "sendBackReason", "null")));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getCaseNumber()).isEqualTo("VR-2026-000123");
    assertThat(record.getCaseLanguage()).isEqualTo("es");
    JsonNode data = objectMapper.readTree(record.getData());
    assertThat(data.get("plateNumber").asString()).isEqualTo("ABC124");
    assertThat(data.get("owner").get("age").asInt()).isEqualTo(10);
    assertThat(data.get("sendBackReason").isNull()).isTrue();
    assertThat(data.get("caseNumber").asString()).isEqualTo("VR-2026-000123");
  }

  @Test
  void caseNamedSetsTheApplicantNameAndLeavesTheDataAlone() {
    caseHistoryIngest.apply(batch(started(1), named(2, " Bart Simpson ")));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getApplicantName()).isEqualTo("Bart Simpson");
    assertThat(record.getData()).isEqualTo("{}");
  }

  @Test
  void nameVariablesInTheDataDoNotNameTheCase() {
    caseHistoryIngest.apply(
        batch(started(1), data(2, "firstName", "\"Bart\""), data(3, "lastName", "\"Simpson\"")));

    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getApplicantName()).isNull();
  }

  @Test
  void userStepIsOpenedAssignedAndCompletedWithItsOutcome() {
    caseHistoryIngest.apply(
        batch(
            started(1),
            opened(2, "task-1", "user", "Task_Review", null, "civil-servant"),
            assigned(3, "task-1", "homer"),
            completed(4, "task-1", "homer", "sendback")));

    CaseHistoryStep step =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi).getFirst();
    assertThat(step.getStepId()).isEqualTo(scoped("task-1"));
    assertThat(step.getKind()).isEqualTo("user");
    assertThat(step.getTaskKey()).isEqualTo("Task_Review");
    assertThat(step.getName()).isEqualTo("Task_Review name");
    assertThat(step.getFormRef()).isEqualTo("Task_Review-form");
    assertThat(step.getCandidateGroup()).isEqualTo("civil-servant");
    assertThat(step.getStatus()).isEqualTo(CaseHistoryStep.COMPLETED);
    assertThat(step.getAssignee()).isEqualTo("homer");
    assertThat(step.getCreatedAt()).isEqualTo(at(2));
    assertThat(step.getAssignedAt()).isEqualTo(at(3));
    assertThat(step.getEndedAt()).isEqualTo(at(4));
    assertThat(step.getOutcome()).isEqualTo("sendback");
  }

  @Test
  void waitStepIsCancelled() {
    caseHistoryIngest.apply(
        batch(
            started(1),
            opened(2, "act-1", "wait", "Receive_Payment", null, null),
            cancelled(3, "act-1")));

    CaseHistoryStep step =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi).getFirst();
    assertThat(step.getKind()).isEqualTo("wait");
    assertThat(step.getStatus()).isEqualTo(CaseHistoryStep.CANCELLED);
    assertThat(step.getEndedAt()).isEqualTo(at(3));
    assertThat(step.getAssignee()).isNull();
    assertThat(step.getAssignedAt()).isNull();
  }

  @Test
  void anUnclaimAndAWaitCompletionWithoutAssigneeAreApplied() {
    Applied result =
        (Applied)
            caseHistoryIngest.apply(
                batch(
                    started(1),
                    opened(2, "task-1", "user", "Task_Review", null, "civil-servant"),
                    assigned(3, "task-1", "homer"),
                    assigned(4, "task-1", null),
                    opened(5, "act-1", "wait", "Task_WaitForPayment", null, null),
                    completed(6, "act-1", null, null)));

    assertThat(result).isEqualTo(new Applied(6, 6));
    List<CaseHistoryStep> list =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi);
    assertThat(list.get(0).getStatus()).isEqualTo(CaseHistoryStep.OPEN);
    assertThat(list.get(0).getAssignee()).isNull();
    assertThat(list.get(0).getAssignedAt()).isNull();
    assertThat(list.get(1).getStatus()).isEqualTo(CaseHistoryStep.COMPLETED);
    assertThat(list.get(1).getAssignee()).isNull();
    assertThat(list.get(1).getEndedAt()).isEqualTo(at(6));
  }

  @Test
  void stepOpenedWithAnAssigneeIsAssignedAtCreation() {
    caseHistoryIngest.apply(
        batch(started(1), opened(2, "task-1", "user", "Task_Submit", "bart", null)));

    CaseHistoryStep step =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi).getFirst();
    assertThat(step.getStatus()).isEqualTo(CaseHistoryStep.OPEN);
    assertThat(step.getAssignee()).isEqualTo("bart");
    assertThat(step.getAssignedAt()).isEqualTo(at(2));
  }

  @Test
  void aRepeatedTaskGivesTwoStepsInOrder() {
    caseHistoryIngest.apply(
        batch(
            started(1),
            opened(2, "task-1", "user", "Task_Review", null, "civil-servant"),
            completed(3, "task-1", "homer", "sendback"),
            opened(4, "task-2", "user", "Task_Review", null, "civil-servant")));

    List<CaseHistoryStep> list =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi);
    assertThat(list)
        .extracting(CaseHistoryStep::getStepId)
        .containsExactly(scoped("task-1"), scoped("task-2"));
    assertThat(list).extracting(CaseHistoryStep::getPosition).containsExactly(0, 1);
    assertThat(list)
        .extracting(CaseHistoryStep::getStatus)
        .containsExactly(CaseHistoryStep.COMPLETED, CaseHistoryStep.OPEN);
  }

  @Test
  void caseEndedCompletedNamesTheEndEvent() {
    caseHistoryIngest.apply(batch(started(1), ended(2, "completed", "EndEvent_Registered", null)));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.COMPLETED);
    assertThat(record.getOutcome()).isEqualTo("EndEvent_Registered");
    assertThat(record.getEndedAt()).isEqualTo(at(2));
    assertThat(record.getUpdatedAt()).isEqualTo(at(2));
  }

  @Test
  void caseEndedCancelledHasNoOutcomeAndKeepsData() {
    caseHistoryIngest.apply(
        batch(started(1), data(2, "plateNumber", "\"ABC123\""), ended(3, "cancelled", null, "x")));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.CANCELLED);
    assertThat(record.getOutcome()).isNull();
    assertThat(record.getEndedAt()).isEqualTo(at(3));
    assertThat(record.getData()).contains("ABC123");
  }

  @Test
  void overlongVariableValuesAreClippedInTheirColumnsAndKeptWholeInData() {
    String longValue = "x".repeat(5000);
    caseHistoryIngest.apply(
        batch(
            started(1),
            data(2, "caseNumber", "\"" + longValue + "\""),
            opened(3, "task-1", "user", "Task_Review", null, "civil-servant"),
            completed(4, "task-1", "homer", longValue)));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getCaseNumber()).hasSize(255);
    assertThat(objectMapper.readTree(record.getData()).get("caseNumber").asString()).hasSize(5000);
    assertThat(
            caseHistoryStepRepository
                .findByProcessInstanceIdOrderByPosition(pi)
                .getFirst()
                .getOutcome())
        .hasSize(255);
  }

  @Test
  void overlongEngineStringsAreClippedAndTheStepIsStillFound() {
    String longText = "y".repeat(300);
    CaseEvent start =
        new CaseEvent(
            UUID.randomUUID().toString(),
            1L,
            at(1),
            "case-started",
            longText,
            longText,
            longText,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    CaseEvent open =
        new CaseEvent(
            UUID.randomUUID().toString(),
            2L,
            at(2),
            "step-opened",
            null,
            null,
            null,
            null,
            longText,
            null,
            scoped(longText),
            "user",
            longText,
            longText,
            longText,
            longText,
            null,
            null,
            null,
            null);

    Applied result =
        (Applied)
            caseHistoryIngest.apply(
                batch(
                    start,
                    open,
                    completed(3, longText, longText, "approve"),
                    ended(4, "completed", longText, null)));

    assertThat(result).isEqualTo(new Applied(4, 4));
    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getServiceKey()).hasSize(255);
    assertThat(record.getProcessDefinitionId()).hasSize(255);
    assertThat(record.getStartedBy()).hasSize(255);
    assertThat(record.getOutcome()).hasSize(255);
    CaseHistoryStep step =
        caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi).getFirst();
    assertThat(step.getStepId()).hasSize(255);
    assertThat(step.getTaskKey()).hasSize(255);
    assertThat(step.getName()).hasSize(255);
    assertThat(step.getFormRef()).hasSize(255);
    assertThat(step.getCandidateGroup()).hasSize(255);
    assertThat(step.getAssignee()).hasSize(255);
    assertThat(step.getStatus()).isEqualTo(CaseHistoryStep.COMPLETED);
    assertThat(step.getOutcome()).isEqualTo("approve");
  }

  @Test
  void duplicatesAreAcceptedAndChangeNothing() {
    caseHistoryIngest.apply(batch(started(1), data(2, "plateNumber", "\"ABC123\"")));

    Applied again =
        (Applied) caseHistoryIngest.apply(batch(started(1), data(2, "plateNumber", "\"CHANGED\"")));

    assertThat(again).isEqualTo(new Applied(0, 2));
    assertThat(
            objectMapper
                .readTree(caseHistoryRepository.findById(pi).orElseThrow().getData())
                .get("plateNumber"))
        .hasToString("\"ABC123\"");
  }

  @Test
  void aBatchOverlappingTheLastSeqAppliesOnlyTheNewEvents() {
    caseHistoryIngest.apply(batch(started(1), data(2, "a", "1")));

    Applied result =
        (Applied) caseHistoryIngest.apply(batch(data(2, "a", "99"), data(3, "b", "2")));

    assertThat(result).isEqualTo(new Applied(1, 3));
    JsonNode data =
        objectMapper.readTree(caseHistoryRepository.findById(pi).orElseThrow().getData());
    assertThat(data.get("a").asInt()).isEqualTo(1);
    assertThat(data.get("b").asInt()).isEqualTo(2);
  }

  @Test
  void aGapIsRefusedWithTheExpectedSeqAndAppliesNothing() {
    caseHistoryIngest.apply(batch(started(1)));

    assertThat(caseHistoryIngest.apply(batch(data(3, "a", "1"), data(4, "b", "2"))))
        .isEqualTo(new Gap(2));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getLastSeq()).isEqualTo(1);
    assertThat(record.getData()).isEqualTo("{}");
  }

  @Test
  void aGapInsideTheBatchAppliesNothing() {
    caseHistoryIngest.apply(batch(started(1)));

    assertThat(caseHistoryIngest.apply(batch(data(2, "a", "1"), data(4, "b", "2"))))
        .isEqualTo(new Gap(2));

    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getData()).isEqualTo("{}");
  }

  @Test
  void anUnknownCaseStartingAfterSeqOneIsAGapAndStoresNothing() {
    assertThat(caseHistoryIngest.apply(batch(data(2, "a", "1")))).isEqualTo(new Gap(1));

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
  }

  @Test
  void aFirstEventOtherThanCaseStartedAtSeqOneCreatesTheRecord() {
    assertThat(caseHistoryIngest.apply(batch(data(1, "a", "1")))).isEqualTo(new Applied(1, 1));

    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.RUNNING);
    assertThat(record.getServiceKey()).isNull();
    assertThat(record.getStartedAt()).isEqualTo(at(1));
  }

  @Test
  void anEventForAnUnknownStepIsSkippedAndTheSeqAdvances() {
    Applied result =
        (Applied) caseHistoryIngest.apply(batch(started(1), completed(2, "nope", "homer", "x")));

    assertThat(result).isEqualTo(new Applied(2, 2));
    assertThat(caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi)).isEmpty();
  }

  @Test
  void aFailureInsideTheBatchRollsBackTheWholeBatch() {
    String other = pi;
    caseHistoryIngest.apply(
        batch(started(1), opened(2, "shared-step", "user", "Task_Submit", null, null)));
    pi = "pi-" + UUID.randomUUID();

    assertThatThrownBy(
            () ->
                caseHistoryIngest.apply(
                    batch(
                        started(1),
                        data(2, "a", "1"),
                        opened(3, "shared-step", "user", "Task_Submit", null, null))))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(caseHistoryRepository.findById(pi)).isEmpty();
    assertThat(caseHistoryRepository.findById(other).orElseThrow().getLastSeq()).isEqualTo(2);
  }

  @Test
  void aLateEventAfterDeleteLeavesTheTombstone() {
    caseHistoryIngest.apply(
        batch(
            started(1),
            data(2, "plateNumber", "\"ABC123\""),
            opened(3, "task-1", "user", "Task_Submit", "bart", null)));
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getStartedBy()).isEqualTo("bart");
    caseHistoryIngest.apply(batch(named(4, "Bart Simpson")));
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().getApplicantName())
        .isEqualTo("Bart Simpson");
    transactionTemplate.executeWithoutResult(
        status -> {
          caseHistoryStepRepository.deleteByProcessInstanceId(pi);
          caseHistoryRepository.findById(pi).orElseThrow().markDeleted(at(5));
        });

    Applied result =
        (Applied)
            caseHistoryIngest.apply(
                batch(
                    cancelled(5, "task-1"),
                    ended(6, "cancelled", null, "draft deleted"),
                    data(9, "a", "1")));

    assertThat(result).isEqualTo(new Applied(0, 9));
    CaseHistory record = caseHistoryRepository.findById(pi).orElseThrow();
    assertThat(record.getStatus()).isEqualTo(CaseHistory.DELETED);
    assertThat(record.getData()).isNull();
    assertThat(record.getStartedBy()).isNull();
    assertThat(record.getApplicantName()).isNull();
    assertThat(record.getServiceKey()).isNull();
    assertThat(record.getOutcome()).isNull();
    assertThat(caseHistoryStepRepository.findByProcessInstanceIdOrderByPosition(pi)).isEmpty();
  }

  @Test
  void aTombstoneWithoutEventsStaysDeleted() {
    caseHistoryIngest.apply(batch(started(1)));
    transactionTemplate.executeWithoutResult(
        status -> caseHistoryRepository.findById(pi).orElseThrow().markDeleted(at(2)));

    assertThat(caseHistoryIngest.apply(batch(started(1)))).isEqualTo(new Applied(0, 1));
    assertThat(caseHistoryRepository.findById(pi).orElseThrow().isDeleted()).isTrue();
  }

  private CaseEventBatch batch(CaseEvent... events) {
    return new CaseEventBatch(pi, List.of(events));
  }

  /** Makes a step id unique among the tests, except "shared-step". */
  private String scoped(String stepId) {
    return stepId.equals("shared-step") ? stepId : pi + "/" + stepId;
  }

  private static Instant at(long seq) {
    return T0.plusSeconds(seq - 1);
  }

  private static CaseEvent started(long seq) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        "case-started",
        "vehicleRegistration",
        "vehicleRegistration:3:abc",
        "bart",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static CaseEvent named(long seq, String applicantName) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        "case-named",
        null,
        null,
        null,
        null,
        applicantName,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private CaseEvent data(long seq, String name, String valueJson) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        "data-changed",
        null,
        null,
        null,
        null,
        name,
        objectMapper.readTree(valueJson),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private CaseEvent opened(
      long seq, String stepId, String kind, String taskKey, String assignee, String group) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        "step-opened",
        null,
        null,
        null,
        null,
        taskKey + " name",
        null,
        scoped(stepId),
        kind,
        taskKey,
        "user".equals(kind) ? taskKey + "-form" : null,
        group,
        assignee,
        null,
        null,
        null,
        null);
  }

  private CaseEvent assigned(long seq, String stepId, String assignee) {
    return step(seq, "step-assigned", stepId, assignee, null);
  }

  private CaseEvent completed(long seq, String stepId, String assignee, String outcome) {
    return step(seq, "step-completed", stepId, assignee, outcome);
  }

  private CaseEvent cancelled(long seq, String stepId) {
    return step(seq, "step-cancelled", stepId, null, null);
  }

  private CaseEvent step(long seq, String type, String stepId, String assignee, String outcome) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        type,
        null,
        null,
        null,
        null,
        null,
        null,
        scoped(stepId),
        null,
        null,
        null,
        null,
        assignee,
        outcome,
        null,
        null,
        null);
  }

  private static CaseEvent ended(long seq, String status, String endActivityId, String reason) {
    return new CaseEvent(
        UUID.randomUUID().toString(),
        seq,
        at(seq),
        "case-ended",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        status,
        endActivityId,
        reason);
  }
}
