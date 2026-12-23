package com.taskora.notification.adapter.in.scheduling;

import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.application.port.out.PushWakeUpPort;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Relais de la file push : toutes les 5 s, et au réveil après validation (2 fils, file de 1, le
 * surplus est ignoré). Désactivé ({@code NOTIFICATION_PUSH_RELAY_ENABLED=false}), il n'envoie rien,
 * réveil compris. Les journaux ne portent que la classe d'une erreur.
 */
public final class PushRelayScheduler implements PushWakeUpPort, SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(PushRelayScheduler.class);
  private static final Duration INTERVAL = Duration.ofSeconds(5);
  private static final Duration STOP_WAIT = Duration.ofSeconds(10);
  private static final int BATCH = 50;

  private final DeliverPendingPushUseCase relay;
  private final boolean enabled;
  private volatile boolean running;
  private @Nullable ScheduledExecutorService ticks;
  private volatile @Nullable ExecutorService wakeUps;

  /**
   * Crée le relais.
   *
   * @param relay passage du relais
   * @param enabled faux pour ne jamais envoyer
   */
  public PushRelayScheduler(DeliverPendingPushUseCase relay, boolean enabled) {
    this.relay = relay;
    this.enabled = enabled;
  }

  @Override
  public synchronized void start() {
    if (!enabled || running) {
      return;
    }
    running = true;
    ThreadFactory threads = Thread.ofPlatform().name("push-relay-", 0).daemon(true).factory();
    wakeUps =
        new ThreadPoolExecutor(
            2,
            2,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1),
            threads,
            new ThreadPoolExecutor.DiscardPolicy());
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(threads);
    scheduler.scheduleWithFixedDelay(
        this::pass, INTERVAL.toMillis(), INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    ticks = scheduler;
  }

  @Override
  public void wakeUp() {
    ExecutorService pool = wakeUps;
    if (running && pool != null) {
      pool.execute(this::pass);
    }
  }

  /** Vide les lots complets à la suite ; une panne n'arrête pas la planification. */
  private void pass() {
    try {
      while (running && relay.deliverDue() == BATCH) {
        // lot suivant
      }
    } catch (RuntimeException e) {
      LOG.warn("relais push en échec : {}", e.getClass().getSimpleName());
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    stop(ticks);
    stop(wakeUps);
    ticks = null;
    wakeUps = null;
  }

  private static void stop(@Nullable ExecutorService executor) {
    if (executor == null) {
      return;
    }
    executor.shutdown();
    try {
      if (!executor.awaitTermination(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
        executor.shutdownNow();
      }
    } catch (InterruptedException e) {
      executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
