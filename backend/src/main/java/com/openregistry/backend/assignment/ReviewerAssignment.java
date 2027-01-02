package com.openregistry.backend.assignment;

import com.openregistry.backend.accounts.AccountLinks;
import com.openregistry.backend.casehistory.AfterCommitWorker;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest.ReviewStepOpened;
import com.openregistry.backend.casehistory.CaseHistoryReader;
import com.openregistry.backend.engine.EngineClient;
import com.openregistry.backend.engine.EngineClient.ClaimOutcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Assigns new review tasks to the reviewer {@link ReviewerRule} picks, never to the applicant of
 * the case. A task nobody can take stays with its group.
 */
@Service
public class ReviewerAssignment {

  private static final Logger log = LoggerFactory.getLogger(ReviewerAssignment.class);

  static final int MAX_TRIES = 5;

  private final AssignmentStore assignmentStore;
  private final EngineClient engineClient;
  private final CaseHistoryReader caseHistoryReader;
  private final AccountLinks accountLinks;
  private final AfterCommitWorker afterCommitWorker;
  private final Clock clock;
  private final String reviewerGroup;
  private final int windowDays;
  private final int defaultMaxOpen;

  @Autowired
  public ReviewerAssignment(
      AssignmentStore assignmentStore,
      EngineClient engineClient,
      CaseHistoryReader caseHistoryReader,
      AccountLinks accountLinks,
      AfterCommitWorker afterCommitWorker,
      @Value("${app.assignment.reviewer-group:civil-servant}") String reviewerGroup,
      @Value("${app.assignment.window-days:14}") int windowDays,
      @Value("${app.assignment.default-max-open:20}") int defaultMaxOpen) {
    this(
        assignmentStore,
        engineClient,
        caseHistoryReader,
        accountLinks,
        afterCommitWorker,
        Clock.systemUTC(),
        reviewerGroup,
        windowDays,
        defaultMaxOpen);
  }

  ReviewerAssignment(
      AssignmentStore assignmentStore,
      EngineClient engineClient,
      CaseHistoryReader caseHistoryReader,
      AccountLinks accountLinks,
      AfterCommitWorker afterCommitWorker,
      Clock clock,
      String reviewerGroup,
      int windowDays,
      int defaultMaxOpen) {
    this.assignmentStore = assignmentStore;
    this.engineClient = engineClient;
    this.caseHistoryReader = caseHistoryReader;
    this.accountLinks = accountLinks;
    this.afterCommitWorker = afterCommitWorker;
    this.clock = clock;
    this.reviewerGroup = reviewerGroup;
    this.windowDays = windowDays;
    this.defaultMaxOpen = defaultMaxOpen;
  }

  public String reviewerGroup() {
    return reviewerGroup;
  }

  public int windowDays() {
    return windowDays;
  }

  public int defaultMaxOpen() {
    return defaultMaxOpen;
  }

  @TransactionalEventListener
  void onReviewStepOpened(ReviewStepOpened opened) {
    afterCommitWorker.submit(
        "automatic assignment of task " + opened.stepId(), () -> tryToAssign(opened));
  }

  private void tryToAssign(ReviewStepOpened opened) {
    try {
      assign(opened);
    } catch (RuntimeException e) {
      log.warn(
          "Automatic assignment of task {} of case {} failed ({}); it stays with its group",
          opened.stepId(),
          opened.processInstanceId(),
          e.getClass().getSimpleName());
    }
  }

  /** Only on the worker's one thread, so two tasks opened together do not see the same load. */
  private void assign(ReviewStepOpened opened) {
    if (!reviewerGroup.equals(opened.candidateGroup())
        || opened.serviceKey() == null
        || !assignmentStore.isAutomatic(opened.serviceKey())) {
      return;
    }
    if (assignmentStore.isDecided(opened.stepId())) {
      return;
    }
    String applicant =
        caseHistoryReader.find(opened.processInstanceId()).map(this::applicantOf).orElse(null);
    List<ReviewerRule.Reviewer> everyone = reviewers();
    List<ReviewerRule.Reviewer> eligible =
        everyone.stream().filter(r -> !r.username().equals(applicant)).toList();
    ReviewerRule.Ranking ranking = ReviewerRule.rank(eligible, windowDays);
    List<String> refused = new ArrayList<>();
    String assignee = null;
    String outcome = null;
    for (String candidate :
        ranking.ranked().subList(0, Math.min(MAX_TRIES, ranking.ranked().size()))) {
      ClaimOutcome claim = engineClient.claimTask(opened.stepId(), candidate);
      if (claim == ClaimOutcome.CLAIMED) {
        assignee = candidate;
        break;
      }
      if (claim == ClaimOutcome.TAKEN) {
        outcome = "taken by hand before automatic assignment";
        break;
      }
      refused.add(candidate);
    }
    String reason = ranking.reason();
    if (eligible.size() < everyone.size()) {
      reason += "; " + applicant + " applied for the case and does not review it";
    }
    if (!refused.isEmpty()) {
      reason += "; the engine refused " + String.join(", ", refused);
    }
    if (assignee == null && outcome == null && !ranking.ranked().isEmpty()) {
      outcome = "nobody could take it, the task stays with the group";
    }
    if (outcome != null) {
      reason = outcome + "; " + reason;
    } else if (assignee != null && !ranking.ranked().getFirst().equals(assignee)) {
      reason = "assigned to " + assignee + "; " + reason;
    }
    assignmentStore.record(
        opened.stepId(), opened.processInstanceId(), assignee, reason, clock.instant());
    log.info(
        "Task {} of case {} {}: {}",
        opened.stepId(),
        opened.processInstanceId(),
        assignee == null ? "left with its group" : "assigned to " + assignee,
        reason);
  }

  /** The account of an assisted case's person also before the case has moved to it. */
  private String applicantOf(CaseHistory record) {
    String code = record.getApplicantCode();
    return Optional.ofNullable(code)
        .flatMap(accountLinks::usernameOf)
        .orElse(record.getStartedBy());
  }

  public List<ReviewerRule.Reviewer> reviewers() {
    Instant since = clock.instant().minus(Duration.ofDays(windowDays));
    Set<String> names = assignmentStore.reviewers(reviewerGroup, since);
    Map<String, Long> completed = assignmentStore.completed(reviewerGroup, since);
    Map<String, Integer> open = assignmentStore.open(names);
    Map<String, AssignmentStore.ReviewerSettings> settings = assignmentStore.reviewerSettings();
    List<ReviewerRule.Reviewer> reviewers = new ArrayList<>();
    for (String name : names) {
      AssignmentStore.ReviewerSettings set =
          settings.getOrDefault(name, new AssignmentStore.ReviewerSettings(true, defaultMaxOpen));
      reviewers.add(
          new ReviewerRule.Reviewer(
              name,
              open.getOrDefault(name, 0),
              completed.getOrDefault(name, 0L),
              set.available(),
              set.maxOpen()));
    }
    return reviewers;
  }
}
