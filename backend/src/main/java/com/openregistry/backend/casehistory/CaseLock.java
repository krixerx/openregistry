package com.openregistry.backend.casehistory;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs work on one case at a time, by holding the lock on its case history record. */
@Component
public class CaseLock {

  private final CaseHistoryRepository cases;
  private final TransactionTemplate transactions;

  public CaseLock(CaseHistoryRepository cases, TransactionTemplate transactions) {
    this.cases = cases;
    this.transactions = transactions;
  }

  /** A case whose record has not arrived from the engine yet is worked on without a lock. */
  public <T> T hold(String processInstanceId, Supplier<T> work) {
    return transactions.execute(
        status -> {
          cases.lockById(processInstanceId);
          return work.get();
        });
  }
}
