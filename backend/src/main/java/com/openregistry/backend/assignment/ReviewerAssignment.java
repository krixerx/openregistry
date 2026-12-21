package com.openregistry.backend.assignment;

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
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Assigns a new review task of a service with automatic assignment to a reviewer, by {@link
 * ReviewerRule}, once the case history has recorded the task, never to the case's own applicant. A
 * task nobody fits, or one the engine would not give to anyone, stays with its candidate group;
 * every decision is recorded with its reason.
 */
@Service
public class ReviewerAssignment {

  private static final Logger log = LoggerFactory.getLogger(ReviewerAssignment.class);

  /** Reviewers tried in turn when the engine refuses one, for example after leaving the group. */
  static final int MAX_TRIES = 5;

  private final AssignmentStore store;
  private final EngineClient engine;
  private final CaseHistoryReader cases;
  private final Clock clock;
  private final String reviewerGroup;
  private final int windowDays;
  private final int defaultMaxOpen;

  /** One decision at a time, so two tasks opened together do not both see the same load. */
  private final ReentrantLock deciding = new ReentrantLock();

  @Autowired
  public ReviewerAssignment(
      AssignmentStore store,
      EngineClient engine,
      CaseHistoryReader cases,
      @Value("${app.assignment.reviewer-group:civil-servant}") String reviewerGroup,
      @Value("${app.assignment.window-days:14}") int windowDays,
      @Value("${app.assignment.default-max-open:20}") int defaultMaxOpen) {
    this(store, engine, cases, Clock.systemUTC(), reviewerGroup, windowDays, defaultMaxOpen);
  }

  ReviewerAssignment(
      AssignmentStore store,
      EngineClient engine,
      CaseHistoryReader cases,
      Clock clock,
      String reviewerGroup,
      int windowDays,
      int defaultMaxOpen) {
    this.store = store;
    this.engine = engine;
    this.cases = cases;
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
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void onReviewStepOpened(ReviewStepOpened opened) {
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

  void assign(ReviewStepOpened opened) {
    if (!reviewerGroup.equals(opened.candidateGroup())
        || opened.serviceKey() == null
        || !store.isAutomatic(opened.serviceKey())) {
      return;
    }
    deciding.lock();
    try {
      if (store.isDecided(opened.stepId())) {
        return;
      }
      String applicant =
          cases.find(opened.processInstanceId()).map(CaseHistory::getStartedBy).orElse(null);
      List<ReviewerRule.Reviewer> everyone = reviewers();
      List<ReviewerRule.Reviewer> eligible =
          everyone.stream().filter(r -> !r.username().equals(applicant)).toList();
      ReviewerRule.Ranking ranking = ReviewerRule.rank(eligible, windowDays);
      List<String> refused = new ArrayList<>();
      String assignee = null;
      String outcome = null;
      for (String candidate :
          ranking.ranked().subList(0, Math.min(MAX_TRIES, ranking.ranked().size()))) {
        ClaimOutcome claim = engine.claimTask(opened.stepId(), candidate);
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
      store.record(opened.stepId(), opened.processInstanceId(), assignee, reason, clock.instant());
      log.info(
          "Task {} of case {} {}: {}",
          opened.stepId(),
          opened.processInstanceId(),
          assignee == null ? "left with its group" : "assigned to " + assignee,
          reason);
    } finally {
      deciding.unlock();
    }
  }

  /** Every known reviewer of the group with their load, pace and settings. */
  public List<ReviewerRule.Reviewer> reviewers() {
    Instant since = clock.instant().minus(Duration.ofDays(windowDays));
    Set<String> names = store.reviewers(reviewerGroup, since);
    Map<String, Long> completed = store.completed(reviewerGroup, since);
    Map<String, Integer> open = store.open(names);
    Map<String, AssignmentStore.ReviewerSettings> settings = store.reviewerSettings();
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
