package com.openregistry.backend.casehistory;

import static org.assertj.core.api.Assertions.assertThat;

import com.openregistry.backend.engine.EngineClient;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.ObjectMapper;

/** Two writers of one case's shared state do not overwrite each other. */
@SpringBootTest
class CaseLockTest {

  @Autowired CaseLock locks;
  @Autowired CaseHistoryIngest ingest;
  @Autowired ObjectMapper json;
  @MockitoBean EngineClient engine;
  @MockitoBean S3Client s3Client;
  @MockitoBean S3Presigner s3Presigner;

  @Test
  void theSecondWriterReadsWhatTheFirstWrote() throws Exception {
    String pi = "pi-" + UUID.randomUUID();
    new CaseFixtures(ingest, json)
        .start(pi, "vehicleRegistration", "bart", Instant.parse("2026-12-01T10:00:00Z"))
        .apply();
    AtomicReference<String> signatures = new AtomicReference<>("");
    CountDownLatch firstHasRead = new CountDownLatch(1);

    try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
      Future<?> first =
          threads.submit(
              () ->
                  locks.hold(
                      pi,
                      () -> {
                        String read = signatures.get();
                        firstHasRead.countDown();
                        pause();
                        signatures.set(read + "a");
                        return null;
                      }));
      assertThat(firstHasRead.await(5, TimeUnit.SECONDS)).isTrue();
      locks.hold(
          pi,
          () -> {
            signatures.set(signatures.get() + "b");
            return null;
          });
      first.get(5, TimeUnit.SECONDS);
    }

    assertThat(signatures.get()).isEqualTo("ab");
  }

  @Test
  void aCaseWithoutARecordIsStillWorkedOn() {
    assertThat(locks.<String>hold("pi-unknown", () -> "done")).isEqualTo("done");
  }

  private static void pause() {
    try {
      Thread.sleep(300);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
