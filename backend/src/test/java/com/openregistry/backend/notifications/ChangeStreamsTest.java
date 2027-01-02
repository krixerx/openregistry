package com.openregistry.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Who hears of a change, the limits, and that a bad connection delays nobody else. */
class ChangeStreamsTest {

  private static final Instant T0 = Instant.parse("2026-12-01T08:00:00Z");
  private static final StreamSettings SETTINGS =
      new StreamSettings(Duration.ofSeconds(25), Duration.ofMinutes(30), 10, 12);

  private final SettableClock clock = new SettableClock();
  private final ChangeStreams changeStreams = new ChangeStreams(SETTINGS, clock);

  @AfterEach
  void stop() {
    changeStreams.close();
    changeStreams.stop();
  }

  @Test
  void aChangeReachesEveryStreamOfTheNamedUserAndNoOther() throws Exception {
    Recorder one = open("bart");
    Recorder two = open("bart");
    Recorder other = open("lisa");

    changeStreams.changed("bart", "pi-1");
    changeStreams.changed("lisa", "pi-2");

    assertThat(one.next()).contains("event:changed").contains("pi-1");
    assertThat(two.next()).contains("pi-1");
    assertThat(other.next()).contains("pi-2");
    assertThat(other.sent).isEmpty();
  }

  @Test
  void theEleventhStreamOfAUserEndsTheirOldest() throws Exception {
    List<Recorder> ten = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      ten.add(open("bart"));
    }
    Recorder eleventh = open("bart");

    assertThat(ten.getFirst().completed.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(changeStreams.openCount()).isEqualTo(10);
    changeStreams.changed("bart", "pi-1");
    assertThat(eleventh.next()).contains("pi-1");
    assertThat(ten.get(1).next()).contains("pi-1");
    assertThat(ten.getFirst().sent).isEmpty();
  }

  @Test
  void aFullServerRefusesANewUserButStillReplacesAnOwnStream() throws Exception {
    for (int i = 0; i < 10; i++) {
      open("bart");
    }
    open("lisa");
    open("homer");

    assertThatThrownBy(() -> changeStreams.open("marge"))
        .isInstanceOf(ChangeStreams.FullException.class);
    open("bart");
    assertThat(changeStreams.openCount()).isEqualTo(12);
  }

  @Test
  void aSlowOrDeadConnectionDelaysNeitherTheCallerNorTheOthers() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch stuck = new CountDownLatch(1);
    AtomicInteger sends = new AtomicInteger();
    changeStreams.open(
        "bart",
        new SseEmitter(0L) {
          @Override
          public void send(SseEventBuilder event) {
            if (sends.incrementAndGet() > 1) {
              stuck.countDown();
              awaitQuietly(release);
            }
          }
        });
    await(() -> sends.get() == 1);
    changeStreams.open(
        "bart",
        new SseEmitter(0L) {
          @Override
          public void send(SseEventBuilder event) throws IOException {
            throw new IOException("gone");
          }
        });
    await(() -> changeStreams.openCount() == 1);
    Recorder healthy = open("bart");

    changeStreams.changed("bart", "pi-1");

    assertThat(stuck.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(healthy.next()).contains("pi-1");
    assertThat(release.getCount()).isEqualTo(1);
    release.countDown();
  }

  @Test
  void aHeartbeatKeepsAStreamUntilItWouldPassThirtyMinutes() throws Exception {
    Recorder stream = open("bart");

    clock.now = T0.plus(Duration.ofMinutes(29));
    changeStreams.heartbeat();
    assertThat(stream.next()).startsWith(":keep");
    assertThat(changeStreams.openCount()).isEqualTo(1);

    clock.now = T0.plus(Duration.ofMinutes(29)).plusSeconds(40);
    changeStreams.heartbeat();
    assertThat(stream.completed.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(changeStreams.openCount()).isZero();
  }

  @Test
  void stoppingTheApplicationEndsTheStreamsBeforeTheWebServerWaitsForThem() throws Exception {
    CountDownLatch endedInTime = new CountDownLatch(1);
    Recorder stream = new Recorder();
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context.registerBean(ChangeStreams.class, () -> new ChangeStreams(SETTINGS, clock));
      context.registerBean(
          SmartLifecycle.class,
          () ->
              new SmartLifecycle() {
                private boolean running;

                @Override
                public void start() {
                  running = true;
                }

                @Override
                public void stop() {
                  running = false;
                  if (awaitQuietly(stream.completed)) {
                    endedInTime.countDown();
                  }
                }

                @Override
                public boolean isRunning() {
                  return running;
                }
              });
      context.refresh();
      context.getBean(ChangeStreams.class).open("bart", stream);
    }
    assertThat(endedInTime.getCount()).isZero();
  }

  @Test
  void aStoppingInstanceTakesNoNewStream() {
    changeStreams.close();
    assertThatThrownBy(() -> changeStreams.open("bart"))
        .isInstanceOf(ChangeStreams.FullException.class);
  }

  private Recorder open(String user) throws InterruptedException {
    Recorder recorder = new Recorder();
    changeStreams.open(user, recorder);
    assertThat(recorder.next()).startsWith(":open");
    return recorder;
  }

  private static boolean awaitQuietly(CountDownLatch latch) {
    try {
      return latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private interface Condition {
    boolean met();
  }

  private static void await(Condition condition) throws InterruptedException {
    Instant end = Instant.now().plusSeconds(5);
    while (!condition.met()) {
      assertThat(Instant.now()).as("waited too long").isBefore(end);
      Thread.sleep(10);
    }
  }

  /** Keeps what it is given instead of writing it. */
  private static final class Recorder extends SseEmitter {
    final BlockingQueue<String> sent = new LinkedBlockingQueue<>();
    final CountDownLatch completed = new CountDownLatch(1);

    Recorder() {
      super(0L);
    }

    @Override
    public void send(SseEventBuilder event) {
      sent.add(
          event.build().stream()
              .map(part -> String.valueOf(part.getData()))
              .collect(Collectors.joining()));
    }

    @Override
    public void complete() {
      completed.countDown();
    }

    String next() throws InterruptedException {
      String event = sent.poll(5, TimeUnit.SECONDS);
      assertThat(event).as("an event").isNotNull();
      return event;
    }
  }

  private static final class SettableClock extends Clock {
    volatile Instant now = T0;

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
