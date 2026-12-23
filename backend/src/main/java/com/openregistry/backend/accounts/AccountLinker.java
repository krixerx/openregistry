package com.openregistry.backend.accounts;

import com.openregistry.backend.casehistory.CaseChanged;
import com.openregistry.backend.casehistory.CaseHistory;
import com.openregistry.backend.casehistory.CaseHistoryIngest;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Links a verified personal code to the account that signed in with it, and moves that person's
 * assisted cases from {@code person:<id>} to the account: {@code initiator}, read grants, open
 * applicant tasks and the case history's owner. Runs once per new link; a failed run is retried on
 * a later request, and every step can be repeated.
 */
@Service
public class AccountLinker {

  private static final Logger log = LoggerFactory.getLogger(AccountLinker.class);

  private static final Pattern PERSONAL_CODE = Pattern.compile("[A-Z0-9]{11}");

  private final AccountLinks links;
  private final CaseHistoryRepository cases;
  private final EngineClient engine;
  private final TransactionTemplate transactions;
  private final ApplicationEventPublisher publisher;

  /** Code and account pairs known to be linked, so most requests touch no table. */
  private final Set<String> settled = ConcurrentHashMap.newKeySet();

  private final Set<String> reportedConflicts = ConcurrentHashMap.newKeySet();

  public AccountLinker(
      AccountLinks links,
      CaseHistoryRepository cases,
      EngineClient engine,
      TransactionTemplate transactions,
      ApplicationEventPublisher publisher) {
    this.links = links;
    this.cases = cases;
    this.engine = engine;
    this.transactions = transactions;
    this.publisher = publisher;
  }

  /** Called for every request whose token carries a {@code personal_code} claim. */
  public void signedIn(String personalCode, String username) {
    if (personalCode == null
        || username == null
        || username.isBlank()
        || !PERSONAL_CODE.matcher(personalCode).matches()) {
      return;
    }
    String key = personalCode + '\n' + username;
    if (settled.contains(key)) {
      return;
    }
    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    links.insert(personalCode, username, now);
    Optional<String> owner = links.usernameOf(personalCode);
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
    if (!links.claim(personalCode, username, now)) {
      if (links.isLinked(personalCode, username)) {
        settled.add(key);
      }
      return;
    }
    try {
      int moved = moveCases(personalCode, username);
      links.done(personalCode, now, Instant.now());
      settled.add(key);
      if (moved > 0) {
        log.info("Moved {} assisted case(s) to account {}", moved, username);
      }
    } catch (RuntimeException e) {
      links.release(personalCode, now);
      log.error(
          "Moving the assisted cases to account {} failed ({}); retried on a request after {}",
          username,
          e.getClass().getSimpleName(),
          AccountLinks.RETRY_AFTER);
    }
  }

  @TransactionalEventListener
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void onAssistedCaseRecorded(CaseHistoryIngest.AssistedCaseRecorded recorded) {
    caseRecorded(recorded.processInstanceId());
  }

  /**
   * Called once the case history holds a new assisted case. A case started for a person whose code
   * is already linked, but recorded only after their cases were moved, is moved here; if that
   * fails, the link is reopened so the account's next request moves it.
   */
  public void caseRecorded(String processInstanceId) {
    CaseHistory record = cases.findById(processInstanceId).orElse(null);
    if (record == null
        || record.getApplicantCode() == null
        || record.getStartedBy() == null
        || !record.getStartedBy().startsWith("person:")) {
      return;
    }
    String code = record.getApplicantCode();
    Optional<String> owner = links.usernameOf(code);
    if (owner.isEmpty()) {
      return;
    }
    try {
      if (moveCase(processInstanceId, owner.get())) {
        log.info("Moved a newly recorded assisted case to account {}", owner.get());
      }
    } catch (RuntimeException e) {
      links.reopen(code);
      settled.remove(code + '\n' + owner.get());
      log.error(
          "Moving a newly recorded assisted case to account {} failed ({}); retried on its next"
              + " request",
          owner.get(),
          e.getClass().getSimpleName());
    }
  }

  private int moveCases(String personalCode, String username) {
    int moved = 0;
    for (String id : cases.unlinkedIdsOf(personalCode)) {
      if (moveCase(id, username)) {
        moved++;
      }
    }
    return moved;
  }

  /** Moves one case from its {@code person:} owner to the account; false if it has none. */
  private boolean moveCase(String id, String username) {
    CaseHistory record = cases.findById(id).orElse(null);
    if (record == null
        || record.getStartedBy() == null
        || !record.getStartedBy().startsWith("person:")) {
      return false;
    }
    String person = record.getStartedBy();
    if (CaseHistory.RUNNING.equals(record.getStatus())) {
      moveRunningCase(id, person, username);
    }
    engine.grantRead(username, EngineClient.HISTORIC_PROCESS_INSTANCE, id);
    transactions.executeWithoutResult(
        status -> {
          cases.lockById(id).ifPresent(locked -> locked.linkTo(username));
          publisher.publishEvent(new CaseChanged(id));
        });
    return true;
  }

  private void moveRunningCase(String id, String person, String username) {
    try {
      // A run that failed after this write starts here again, and the engine moves an owner once.
      if (!username.equals(engine.getStringVariable(id, "initiator"))) {
        engine.setStringVariable(id, "initiator", username);
      }
    } catch (HttpClientErrorException.NotFound e) {
      return;
    }
    engine.grantRead(username, EngineClient.PROCESS_INSTANCE, id);
    for (String taskId : engine.openTaskIds(id, person)) {
      engine.setTaskAssignee(taskId, username);
    }
  }
}
