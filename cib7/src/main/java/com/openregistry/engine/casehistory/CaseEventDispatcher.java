package com.openregistry.engine.casehistory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers the outbox to the backend, per case in sequence order and at least once, with per-case
 * back-off and parking of a case the backend lost (docs/cib7.md, "Case events").
 */
@Component
public class CaseEventDispatcher implements SmartLifecycle {

  private static final Logger LOG = LoggerFactory.getLogger(CaseEventDispatcher.class);
  private static final Duration BACKLOG_LOG_EVERY = Duration.ofMinutes(1);

  private final CaseEventOutbox outbox;
  private final CaseEventClient client;
  private final TransactionTemplate transactions;
  private final boolean enabled;
  private final Duration interval;
  private final Duration initialBackoff;
  private final Duration maxBackoff;
  private final int batchSize;
  private final Clock clock;

  private final Map<String, Backoff> backoffs = new ConcurrentHashMap<>();
  private final Set<String> parked = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean nudged = new AtomicBoolean();
  private volatile ScheduledExecutorService executor;
  private volatile Instant lastBacklogLog = Instant.EPOCH;

  @Autowired
  public CaseEventDispatcher(
      CaseEventOutbox outbox,
      CaseEventClient client,
      PlatformTransactionManager transactionManager,
      @Value("${app.case-history.dispatch.enabled:true}") boolean enabled,
      @Value("${app.case-history.dispatch.interval:PT1S}") Duration interval,
      @Value("${app.case-history.dispatch.initial-backoff:PT1S}") Duration initialBackoff,
      @Value("${app.case-history.dispatch.max-backoff:PT1M}") Duration maxBackoff,
      @Value("${app.case-history.dispatch.batch-size:100}") int batchSize) {
    this(
        outbox,
        client,
        new TransactionTemplate(transactionManager),
        enabled,
        interval,
        initialBackoff,
        maxBackoff,
        batchSize,
        Clock.systemUTC());
  }

  CaseEventDispatcher(
      CaseEventOutbox outbox,
      CaseEventClient client,
      TransactionTemplate transactions,
      boolean enabled,
      Duration interval,
      Duration initialBackoff,
      Duration maxBackoff,
      int batchSize,
      Clock clock) {
    this.outbox = outbox;
    this.client = client;
    this.transactions = transactions;
    this.enabled = enabled;
    this.interval = interval;
    this.initialBackoff = initialBackoff;
    this.maxBackoff = maxBackoff;
    this.batchSize = batchSize;
    this.clock = clock;
  }

  @Override
  public void start() {
    if (!enabled) {
      LOG.info("Case event delivery is off (app.case-history.dispatch.enabled=false)");
      return;
    }
    ScheduledExecutorService started =
        Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread thread = new Thread(r, "case-event-dispatcher");
              thread.setDaemon(true);
              return thread;
            });
    executor = started;
    started.scheduleWithFixedDelay(
        this::safeRound, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
  }

  @Override
  public void stop() {
    ScheduledExecutorService running = executor;
    executor = null;
    if (running != null) {
      running.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return executor != null;
  }

  /** Runs a round soon; several nudges before it starts make one round. */
  public void nudge() {
    ScheduledExecutorService running = executor;
    if (running != null && nudged.compareAndSet(false, true)) {
      try {
        running.execute(
            () -> {
              nudged.set(false);
              safeRound();
            });
      } catch (RuntimeException e) {
        nudged.set(false);
      }
    }
  }

  private void safeRound() {
    try {
      round();
    } catch (RuntimeException e) {
      LOG.error("Case event delivery round failed", e);
    }
  }

  /** One delivery round over the cases that are due, at most {@code batch-size} events. */
  void round() {
    Instant now = clock.instant();
    int budget = batchSize;
    for (String caseId : outbox.pendingCases()) {
      if (budget <= 0) {
        break;
      }
      if (parked.contains(caseId)) {
        continue;
      }
      Backoff backoff = backoffs.get(caseId);
      if (backoff != null && now.isBefore(backoff.next())) {
        continue;
      }
      int limit = budget;
      Integer sent = transactions.execute(status -> deliver(caseId, limit));
      budget -= sent == null ? 0 : sent;
    }
    logBacklog(now);
  }

  private int deliver(String caseId, int limit) {
    List<CaseEventOutbox.Row> rows = consecutive(outbox.claim(caseId, limit));
    if (rows.isEmpty()) {
      return 0;
    }
    long first = rows.getFirst().seq();
    long last = rows.getLast().seq();
    CaseEventClient.Answer answer;
    try {
      answer = client.post(caseId, rows);
    } catch (RuntimeException e) {
      failed(caseId, "unreachable: " + e.getMessage());
      return rows.size();
    }
    if (answer.accepted()) {
      outbox.deleteUpTo(caseId, last);
      backoffs.remove(caseId);
    } else if (answer.gap()) {
      gap(caseId, first, answer.expectedSeq());
    } else {
      failed(caseId, "answered " + answer.status());
    }
    return rows.size();
  }

  /** The leading run of consecutive sequence numbers; the backend refuses a batch with a hole. */
  static List<CaseEventOutbox.Row> consecutive(List<CaseEventOutbox.Row> rows) {
    for (int i = 1; i < rows.size(); i++) {
      if (rows.get(i).seq() != rows.get(i - 1).seq() + 1) {
        return rows.subList(0, i);
      }
    }
    return rows;
  }

  private void gap(String caseId, long first, long expected) {
    if (expected > first) {
      outbox.deleteUpTo(caseId, expected - 1);
      backoffs.remove(caseId);
      nudge();
    } else if (expected < first && !outbox.holdsBelow(caseId, first)) {
      parked.add(caseId);
      backoffs.remove(caseId);
      LOG.error(
          "Case {}: the backend expects event {} but the outbox holds only from {}. The backend"
              + " lost events it had confirmed; delivery for this case is parked until restart.",
          caseId,
          expected,
          first);
    } else {
      failed(caseId, "expects event " + expected + ", which another node is sending");
    }
  }

  private void failed(String caseId, String reason) {
    Backoff backoff =
        backoffs.merge(
            caseId,
            new Backoff(clock.instant().plus(initialBackoff), initialBackoff),
            (old, fresh) -> {
              Duration delay = old.delay().multipliedBy(2);
              if (delay.compareTo(maxBackoff) > 0) {
                delay = maxBackoff;
              }
              return new Backoff(clock.instant().plus(delay), delay);
            });
    LOG.warn(
        "Case {}: event delivery failed ({}); next attempt in {}s",
        caseId,
        reason,
        backoff.delay().toSeconds());
  }

  private void logBacklog(Instant now) {
    if (now.isBefore(lastBacklogLog.plus(BACKLOG_LOG_EVERY))) {
      return;
    }
    lastBacklogLog = now;
    CaseEventOutbox.Backlog backlog = outbox.backlog();
    if (backlog.pending() == 0 || backlog.oldest() == null) {
      return;
    }
    Duration age = Duration.between(backlog.oldest(), now);
    if (age.compareTo(BACKLOG_LOG_EVERY) > 0) {
      LOG.warn(
          "{} case events pending, the oldest {}s old ({} cases parked)",
          backlog.pending(),
          age.toSeconds(),
          parked.size());
    }
  }

  boolean isParked(String caseId) {
    return parked.contains(caseId);
  }

  private record Backoff(Instant next, Duration delay) {}
}
