package com.openregistry.backend.accounts;

import com.openregistry.backend.casehistory.AfterCommitWorker;
import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest.AssistedCaseRecorded;
import com.openregistry.backend.casehistory.CaseHistoryRepository;
import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Links a personal code to the account that signs in with it and moves that person's assisted cases
 * to it. A failed run is tried again on a later request.
 */
@Service
public class AccountLinker {

  private static final Logger log = LoggerFactory.getLogger(AccountLinker.class);

  private static final Pattern PERSONAL_CODE = Pattern.compile("[A-Z0-9]{11}");

  private final AccountLinks accountLinks;
  private final CaseHistoryRepository caseHistoryRepository;
  private final EngineClient engineClient;
  private final TransactionTemplate transactionTemplate;
  private final ApplicationEventPublisher applicationEventPublisher;
  private final AfterCommitWorker afterCommitWorker;

  /** Saves most requests a query. */
  private final Set<String> settled = ConcurrentHashMap.newKeySet();

  private final Set<String> reportedConflicts = ConcurrentHashMap.newKeySet();

  public AccountLinker(
      AccountLinks accountLinks,
      CaseHistoryRepository caseHistoryRepository,
      EngineClient engineClient,
      TransactionTemplate transactionTemplate,
      ApplicationEventPublisher applicationEventPublisher,
      AfterCommitWorker afterCommitWorker) {
    this.accountLinks = accountLinks;
    this.caseHistoryRepository = caseHistoryRepository;
    this.engineClient = engineClient;
    this.transactionTemplate = transactionTemplate;
    this.applicationEventPublisher = applicationEventPublisher;
    this.afterCommitWorker = afterCommitWorker;
  }

  public void signedIn(String personalCode, String username) {
    if (personalCode == null
        || username == null
        || username.isBlank()
        || !PERSONAL_CODE.matcher(personalCode).matches()) {
      return;
    }
    String key = key(personalCode, username);
    if (settled.contains(key)) {
      return;
    }
    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    accountLinks.insert(personalCode, username, now);
    Optional<String> owner = accountLinks.usernameOf(personalCode);
    if (owner.isEmpty()) {
      return;
    }
    if (!owner.get().equals(username)) {
      if (reportedConflicts.add(key)) {
        log.error(
            "Account {} has the personal code already linked to account {}; nothing was linked."
                + " A personal code belongs on one account only.",
            username,
            owner.get());
      }
      return;
    }
    try {
      link(personalCode, username, now);
    } catch (RuntimeException e) {
      accountLinks.release(personalCode, now);
      log.error(
          "Moving the assisted cases to account {} failed ({}); retried on a request after {}",
          username,
          e.getClass().getSimpleName(),
          AccountLinks.RETRY_AFTER);
    }
  }

  /**
   * In the transaction that records the case, so the account's next request moves it even when the
   * work after the commit is lost.
   */
  @EventListener
  void reopen(AssistedCaseRecorded recorded) {
    accountLinks.reopen(recorded.applicantCode());
  }

  @TransactionalEventListener
  void onAssistedCaseRecorded(AssistedCaseRecorded recorded) {
    String code = recorded.applicantCode();
    unsettle(code);
    afterCommitWorker.submit(
        "moving case " + recorded.processInstanceId() + " to its account", () -> linkAgain(code));
  }

  private void linkAgain(String personalCode) {
    Optional<String> owner = accountLinks.usernameOf(personalCode);
    if (owner.isEmpty()) {
      return;
    }
    try {
      link(personalCode, owner.get(), Instant.now().truncatedTo(ChronoUnit.MILLIS));
    } catch (RuntimeException e) {
      accountLinks.reopen(personalCode);
      unsettle(personalCode);
      log.error(
          "Moving a newly recorded assisted case to account {} failed ({}); retried on its next"
              + " request",
          owner.get(),
          e.getClass().getSimpleName());
    }
  }

  /** Does nothing when another thread is at it. */
  private void link(String personalCode, String username, Instant now) {
    if (!accountLinks.claim(personalCode, username, now)) {
      if (accountLinks.isLinked(personalCode, username)) {
        settled.add(key(personalCode, username));
      }
      return;
    }
    int moved = moveCases(personalCode, username);
    if (accountLinks.done(personalCode, now, Instant.now())) {
      settled.add(key(personalCode, username));
    }
    if (moved > 0) {
      log.info("Moved {} assisted case(s) to account {}", moved, username);
    }
  }

  private void unsettle(String personalCode) {
    settled.removeIf(key -> key.startsWith(key(personalCode, "")));
  }

  private static String key(String personalCode, String username) {
    return personalCode + '\n' + username;
  }

  private int moveCases(String personalCode, String username) {
    int moved = 0;
    for (String id : caseHistoryRepository.unlinkedIdsOf(personalCode)) {
      if (moveCase(id, username)) {
        moved++;
      }
    }
    return moved;
  }

  /** False when the case has no {@code person:} owner. */
  private boolean moveCase(String id, String username) {
    CaseHistory record = caseHistoryRepository.findById(id).orElse(null);
    if (record == null
        || record.getStartedBy() == null
        || !record.getStartedBy().startsWith("person:")) {
      return false;
    }
    String person = record.getStartedBy();
    if (CaseHistory.RUNNING.equals(record.getStatus())) {
      moveRunningCase(id, person, username);
    }
    engineClient.grantRead(username, EngineClient.HISTORIC_PROCESS_INSTANCE, id);
    transactionTemplate.executeWithoutResult(
        status -> {
          caseHistoryRepository.lockById(id).ifPresent(locked -> locked.linkTo(username));
          applicationEventPublisher.publishEvent(new CaseChanged(id));
        });
    return true;
  }

  private void moveRunningCase(String id, String person, String username) {
    try {
      // A failed run starts here again, and the engine moves an owner only once.
      if (!username.equals(engineClient.getStringVariable(id, "initiator"))) {
        engineClient.setStringVariable(id, "initiator", username);
      }
    } catch (HttpClientErrorException.NotFound e) {
      return;
    }
    engineClient.grantRead(username, EngineClient.PROCESS_INSTANCE, id);
    for (String taskId : engineClient.openTaskIds(id, person)) {
      engineClient.setTaskAssignee(taskId, username);
    }
  }
}
