package com.openregistry.backend.casehistory;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs work on one case at a time. */
@Component
public class CaseLock {

  /**
   * Each holds a database connection while it calls the engine, so a hung engine may take at most
   * this many of the ten.
   */
  static final int MAX_HELD = 4;

  private static final long WAIT_SECONDS = 5;

  private final Semaphore slots = new Semaphore(MAX_HELD);
  private final CaseHistoryRepository caseHistoryRepository;
  private final TransactionTemplate transactionTemplate;

  public CaseLock(
      CaseHistoryRepository caseHistoryRepository, TransactionTemplate transactionTemplate) {
    this.caseHistoryRepository = caseHistoryRepository;
    this.transactionTemplate = transactionTemplate;
  }

  /** Without a lock when the case has no record yet. */
  public <T> T hold(String processInstanceId, Supplier<T> work) {
    if (!takeSlot()) {
      throw new CaseBusyException();
    }
    try {
      return transactionTemplate.execute(
          status -> {
            caseHistoryRepository.lockById(processInstanceId);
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
