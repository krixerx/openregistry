package com.openregistry.backend.casehistory;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs what follows a stored case event, one piece at a time. On its own thread, because a request
 * holds its database connection until its after-commit listeners are done.
 */
@Component
public class AfterCommitWorker {

  private static final Logger log = LoggerFactory.getLogger(AfterCommitWorker.class);

  private static final int MAX_WAITING = 1_000;

  private final ThreadPoolExecutor thread =
      new ThreadPoolExecutor(
          1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(MAX_WAITING), this::named);

  /**
   * Never throws, because the event is already stored. The work is lost when the queue is full or
   * the backend stops, so the caller must be able to do without it.
   */
  public void submit(String what, Runnable work) {
    try {
      thread.execute(() -> run(what, work));
    } catch (RejectedExecutionException e) {
      log.error("Dropped: {}", what);
    }
  }

  private static void run(String what, Runnable work) {
    try {
      work.run();
    } catch (RuntimeException e) {
      log.error("Failed: {}", what, e);
    }
  }

  private Thread named(Runnable work) {
    return new Thread(work, "after-commit");
  }

  @PreDestroy
  void stop() {
    thread.shutdown();
    try {
      if (!thread.awaitTermination(5, TimeUnit.SECONDS)) {
        thread.shutdownNow();
      }
    } catch (InterruptedException e) {
      thread.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}
