package com.openregistry.backend.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openregistry.backend.casehistory.AfterCommitWorker;
import com.openregistry.backend.casehistory.CaseFixtures;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.casehistory.WorkerGate;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ClaimOutcome;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/**
 * A new task goes to the reviewer expected to finish first, and every outcome is recorded with its
 * reason. The engine is mocked.
 */
@SpringBootTest(
    properties = {
      "app.assignment.reviewer-group=test-reviewers",
      "app.assignment.window-days=14",
      "app.assignment.default-max-open=20"
    })
class ReviewerAssignmentTest {

  private static final String GROUP = "test-reviewers";
  private static final String AUTOMATIC = "autoService";
  private static final String MANUAL = "manualService";

  @Autowired CaseHistoryIngest caseHistoryIngest;
  @Autowired CaseHistoryRepository caseHistoryRepository;
  @Autowired ObjectMapper objectMapper;
  @Autowired AssignmentStore assignmentStore;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired AfterCommitWorker afterCommitWorker;
  @MockitoBean EngineClient engineClient;

  private CaseFixtures caseFixtures;
  private String fast;
  private String slow;
  private final Instant now = Instant.now();

  @BeforeEach
  void setUp() {
    jdbcTemplate.update("delete from assignment_record");
    jdbcTemplate.update("delete from assignment_reviewer");
    jdbcTemplate.update("delete from assignment_service");
    caseFixtures = new CaseFixtures(caseHistoryIngest, objectMapper);
    String tag = UUID.randomUUID().toString().substring(0, 8);
    fast = "fast-" + tag;
    slow = "slow-" + tag;
    // In 14 days fast finished 14 tasks and slow 2; fast holds 2 open.
    history(fast, 14, 2);
    history(slow, 2, 0);
    otherReviewersAway();
    assignmentStore.setAutomatic(AUTOMATIC, true, "admin", now);
  }

  @Test
  void aNewTaskGoesToTheReviewerExpectedToFinishSoonest() {
    when(engineClient.claimTask(anyString(), eq(fast))).thenReturn(ClaimOutcome.CLAIMED);

    String step = openReview(AUTOMATIC);

    verify(engineClient).claimTask(step, fast);
    verify(engineClient, never()).claimTask(step, slow);
    assertThat(decision(step).get("assignee")).isEqualTo(fast);
    assertThat((String) decision(step).get("reason"))
        .startsWith(fast + ": 2 open, 1.00 done per day over 14 days, expected in 3.0 days")
        .contains("; " + slow + " expected in 7.0 days");
  }

  @Test
  void aTaskClaimedMomentsAgoCountsBeforeTheHistoryHearsOfIt() {
    assignmentStore.setReviewer(fast, true, 3, "admin", now);
    when(engineClient.claimTask(anyString(), anyString())).thenReturn(ClaimOutcome.CLAIMED);

    String first = openReview(AUTOMATIC);
    String second = openReview(AUTOMATIC);

    assertThat(decision(first).get("assignee")).isEqualTo(fast);
    assertThat(decision(second).get("assignee")).isEqualTo(slow);
    assertThat((String) decision(second).get("reason")).contains(fast + " (3 open, maximum 3)");
  }

  @Test
  void theApplicantIsNeverTheReviewerOfTheirOwnCase() {
    when(engineClient.claimTask(anyString(), anyString())).thenReturn(ClaimOutcome.CLAIMED);
    var c = caseFixtures.start("pi-" + UUID.randomUUID(), AUTOMATIC, fast, now);
    String step = c.stepId("Task_Review");
    c.openUser("Task_Review", "Task_Review", "review", GROUP, null).apply();
    WorkerGate.awaitIdle(afterCommitWorker);

    verify(engineClient, never()).claimTask(step, fast);
    verify(engineClient).claimTask(step, slow);
    assertThat(decision(step).get("assignee")).isEqualTo(slow);
    assertThat((String) decision(step).get("reason"))
        .contains(fast + " applied for the case and does not review it");
  }

  @Test
  void theEventIsStoredWithoutWaitingForTheEngine() {
    when(engineClient.claimTask(anyString(), eq(fast))).thenReturn(ClaimOutcome.CLAIMED);
    var c = caseFixtures.start("pi-" + UUID.randomUUID(), AUTOMATIC, "bart", now);
    String step = c.stepId("Task_Review");

    try (WorkerGate workerGate = WorkerGate.hold(afterCommitWorker)) {
      c.openUser("Task_Review", "Task_Review", "review", GROUP, null).apply();
      verify(engineClient, never()).claimTask(anyString(), anyString());
    }
    WorkerGate.awaitIdle(afterCommitWorker);

    assertThat(decision(step).get("assignee")).isEqualTo(fast);
  }

  @Test
  void theApplicantOfAnAssistedCaseNotYetMovedToTheirAccountIsNeverItsReviewer() {
    when(engineClient.claimTask(anyString(), anyString())).thenReturn(ClaimOutcome.CLAIMED);
    when(engineClient.getStringVariable(anyString(), eq("initiator")))
        .thenThrow(new IllegalStateException("down"));
    String code = "B" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    jdbcTemplate.update(
        "insert into account_link (personal_code, username, created_at) values (?, ?, ?)",
        code,
        fast,
        Timestamp.from(now));
    var c =
        caseFixtures
            .start("pi-" + UUID.randomUUID(), AUTOMATIC, "service-account", now)
            .data("onBehalfOf", "\"person:p-1\"")
            .data("applicantCode", "\"" + code + "\"");
    String step = c.stepId("Task_Review");
    c.openUser("Task_Review", "Task_Review", "review", GROUP, null).apply();
    WorkerGate.awaitIdle(afterCommitWorker);

    verify(engineClient, never()).claimTask(step, fast);
    assertThat(decision(step).get("assignee")).isEqualTo(slow);
  }

  @Test
  void aManualServiceIsLeftAlone() {
    String step = openReview(MANUAL);

    verify(engineClient, never()).claimTask(anyString(), anyString());
    assertThat(assignmentStore.isDecided(step)).isFalse();
  }

  @Test
  void aTaskThatAlreadyHasAnAssigneeIsLeftAlone() {
    var c = caseFixtures.start("pi-" + UUID.randomUUID(), AUTOMATIC, "bart", now);
    String step = c.stepId("Task_Owner");
    c.openUser("Task_Owner", "Task_Owner", "form", GROUP, "person:p-1").apply();
    WorkerGate.awaitIdle(afterCommitWorker);

    verify(engineClient, never()).claimTask(anyString(), anyString());
    assertThat(assignmentStore.isDecided(step)).isFalse();
  }

  @Test
  void whenNobodyFitsTheTaskStaysWithTheGroupAndTheReasonSaysWhy() {
    assignmentStore.setReviewer(fast, false, 20, "admin", now);
    assignmentStore.setReviewer(slow, true, 1, "admin", now);
    history(slow, 0, 1);

    String step = openReview(AUTOMATIC);

    verify(engineClient, never()).claimTask(anyString(), anyString());
    assertThat(decision(step).get("assignee")).isNull();
    assertThat((String) decision(step).get("reason"))
        .startsWith("nobody fits, the task stays with the group")
        .contains(fast + " (away)");
  }

  @Test
  void aTaskSomeoneTookByHandIsNotTakenFromThem() {
    when(engineClient.claimTask(anyString(), eq(fast))).thenReturn(ClaimOutcome.TAKEN);

    String step = openReview(AUTOMATIC);

    verify(engineClient).claimTask(step, fast);
    verify(engineClient, never()).claimTask(step, slow);
    assertThat(decision(step).get("assignee")).isNull();
    assertThat((String) decision(step).get("reason"))
        .startsWith("taken by hand before automatic assignment");
  }

  @Test
  void aReviewerTheEngineRefusesIsPassedOver() {
    when(engineClient.claimTask(anyString(), eq(fast))).thenReturn(ClaimOutcome.REFUSED);
    when(engineClient.claimTask(anyString(), eq(slow))).thenReturn(ClaimOutcome.CLAIMED);

    String step = openReview(AUTOMATIC);

    assertThat(decision(step).get("assignee")).isEqualTo(slow);
    assertThat((String) decision(step).get("reason"))
        .startsWith("assigned to " + slow)
        .contains("the engine refused " + fast);
  }

  @Test
  void anEngineFailureLeavesTheTaskWithTheGroupAndTheHistoryIntact() {
    when(engineClient.claimTask(anyString(), anyString()))
        .thenThrow(new IllegalStateException("down"));

    String pi = "pi-" + UUID.randomUUID();
    var c = caseFixtures.start(pi, AUTOMATIC, "bart", now);
    String step = c.stepId("Task_Review");
    c.openUser("Task_Review", "Task_Review", "review", GROUP, null).apply();
    WorkerGate.awaitIdle(afterCommitWorker);

    verify(engineClient).claimTask(step, fast);
    assertThat(caseHistoryRepository.findById(pi)).isPresent();
    assertThat(assignmentStore.isDecided(step)).isFalse();
  }

  private String openReview(String service) {
    var c = caseFixtures.start("pi-" + UUID.randomUUID(), service, "bart", now);
    String step = c.stepId("Task_Review");
    c.openUser("Task_Review", "Task_Review", "review", GROUP, null).apply();
    WorkerGate.awaitIdle(afterCommitWorker);
    return step;
  }

  /** {@code done} tasks completed a day ago and {@code open} ones still held. */
  private void history(String reviewer, int done, int open) {
    var c =
        caseFixtures.start(
            "pi-" + UUID.randomUUID(), MANUAL, "bart", now.minus(Duration.ofDays(2)));
    for (int i = 0; i < done; i++) {
      String step = "done-" + i;
      c.at(now.minus(Duration.ofDays(2)))
          .openUser(step, "Task_Review", "review", GROUP, reviewer)
          .at(now.minus(Duration.ofDays(1)))
          .complete(step, reviewer, "approve");
    }
    for (int i = 0; i < open; i++) {
      c.openUser("open-" + i, "Task_Review", "review", GROUP, reviewer);
    }
    c.apply();
  }

  /** The tests share one database. */
  private void otherReviewersAway() {
    for (String name : assignmentStore.reviewers(GROUP, now.minus(Duration.ofDays(14)))) {
      if (!List.of(fast, slow).contains(name)) {
        assignmentStore.setReviewer(name, false, 20, "admin", now);
      }
    }
  }

  private Map<String, Object> decision(String step) {
    return jdbcTemplate.queryForMap(
        "select assignee, reason from assignment_record where step_id = ?", step);
  }
}
