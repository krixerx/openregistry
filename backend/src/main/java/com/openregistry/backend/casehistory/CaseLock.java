package com.openregistry.backend.casehistory;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs work on one case at a time, by holding the lock on its case history record. */
@Component
public class CaseLock {

  /**
   * The work calls the engine while it keeps a database connection, so a hung engine may take at
   * most this many from the pool of ten.
   */
  static final int MAX_HELD = 4;

  private static final long WAIT_SECONDS = 5;

  private final Semaphore slots = new Semaphore(MAX_HELD);
  private final CaseHistoryRepository cases;
  private final TransactionTemplate transactions;

  public CaseLock(CaseHistoryRepository cases, TransactionTemplate transactions) {
    this.cases = cases;
    this.transactions = transactions;
  }

  /** A case whose record has not arrived from the engine yet is worked on without a lock. */
  public <T> T hold(String processInstanceId, Supplier<T> work) {
    if (!takeSlot()) {
      throw new CaseBusyException();
    }
    try {
      return transactions.execute(
          status -> {
            cases.lockById(processInstanceId);
            return work.get();
          });
    } finally {
      slots.release();
    }
  }

  private boolean takeSlot() {
    try {
      return slots.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
