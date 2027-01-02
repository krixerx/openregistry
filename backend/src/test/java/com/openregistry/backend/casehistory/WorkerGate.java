package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Lets a test wait for the {@link AfterCommitWorker}, or hold it up until closed. */
public final class WorkerGate implements AutoCloseable {

  private final CountDownLatch open = new CountDownLatch(1);

  private WorkerGate() {}

  public static void awaitIdle(AfterCommitWorker worker) {
    CountDownLatch reached = new CountDownLatch(1);
    worker.submit("test", reached::countDown);
    try {
      assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  public static WorkerGate hold(AfterCommitWorker worker) {
    WorkerGate gate = new WorkerGate();
    worker.submit(
        "test",
        () -> {
          try {
            gate.open.await(10, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    return gate;
  }

  @Override
  public void close() {
    open.countDown();
  }
}
