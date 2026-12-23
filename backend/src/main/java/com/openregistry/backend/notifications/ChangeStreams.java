package com.openregistry.backend.notifications;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The open change streams of this instance, by username. Every write runs on its own virtual
 * thread, so a slow or dead connection delays neither the caller nor another stream.
 */
@Component
public class ChangeStreams {

  /** Raised when the instance holds as many streams as it may, or is stopping. */
  public static class FullException extends RuntimeException {}

  private static final Logger log = LoggerFactory.getLogger(ChangeStreams.class);

  private record Stream(String username, SseEmitter emitter, Instant opened) {}

  private final StreamSettings settings;
  private final Clock clock;
  private final Map<String, Deque<Stream>> byUser = new HashMap<>();
  private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();
  private int total;
  private boolean closed;

  @Autowired
  public ChangeStreams(StreamSettings settings) {
    this(settings, Clock.systemUTC());
  }

  ChangeStreams(StreamSettings settings, Clock clock) {
    this.settings = settings;
    this.clock = clock;
  }

  /** Opens a stream; the user's oldest one makes room when they hold as many as they may. */
  public SseEmitter open(String username) {
    return open(username, new SseEmitter(0L));
  }

  SseEmitter open(String username, SseEmitter emitter) {
    Stream stream = new Stream(username, emitter, clock.instant());
    Stream oldest = null;
    synchronized (byUser) {
      if (closed) {
        throw new FullException();
      }
      Deque<Stream> own = byUser.getOrDefault(username, new ArrayDeque<>());
      if (own.size() >= settings.maxPerUser()) {
        oldest = own.removeFirst();
        total--;
      } else if (total >= settings.maxTotal()) {
        throw new FullException();
      }
      own.addLast(stream);
      byUser.put(username, own);
      total++;
    }
    emitter.onCompletion(() -> remove(stream));
    emitter.onError(e -> remove(stream));
    if (oldest != null) {
      end(oldest);
    }
    write(stream, SseEmitter.event().comment("open"));
    return emitter;
  }

  /** Tells every open stream of this user that one of their cases changed. */
  public void changed(String username, String processInstanceId) {
    for (Stream stream : of(username)) {
      write(stream, SseEmitter.event().name("changed").data(processInstanceId));
    }
  }

  /**
   * Keeps proxies from closing quiet streams, finds the dead ones, and ends a stream that would
   * pass its greatest age before the next round.
   */
  @Scheduled(fixedRateString = "${app.notifications.stream.heartbeat}")
  void heartbeat() {
    Instant tooOld = clock.instant().plus(settings.heartbeat()).minus(settings.maxAge());
    for (Stream stream : all()) {
      if (stream.opened().isBefore(tooOld)) {
        remove(stream);
        end(stream);
      } else {
        write(stream, SseEmitter.event().comment("keep"));
      }
    }
  }

  int openCount() {
    synchronized (byUser) {
      return total;
    }
  }

  /**
   * Ends every stream before the web server stops: its graceful shutdown waits for open responses,
   * so one open page would hold up every restart.
   */
  @EventListener(ContextClosedEvent.class)
  void close() {
    synchronized (byUser) {
      closed = true;
    }
    all().forEach(this::end);
  }

  @PreDestroy
  void stop() {
    writers.shutdown();
  }

  private void write(Stream stream, SseEmitter.SseEventBuilder event) {
    writers.execute(
        () -> {
          try {
            stream.emitter().send(event);
          } catch (IOException | IllegalStateException e) {
            log.debug("A change stream is gone ({})", e.getClass().getSimpleName());
            remove(stream);
          }
        });
  }

  private void end(Stream stream) {
    writers.execute(stream.emitter()::complete);
  }

  private void remove(Stream stream) {
    synchronized (byUser) {
      Deque<Stream> own = byUser.get(stream.username());
      if (own != null && own.remove(stream)) {
        total--;
        if (own.isEmpty()) {
          byUser.remove(stream.username());
        }
      }
    }
  }

  private List<Stream> of(String username) {
    synchronized (byUser) {
      Deque<Stream> own = byUser.get(username);
      return own == null ? List.of() : List.copyOf(own);
    }
  }

  private List<Stream> all() {
    synchronized (byUser) {
      List<Stream> all = new ArrayList<>(total);
      byUser.values().forEach(all::addAll);
      return all;
    }
  }
}
