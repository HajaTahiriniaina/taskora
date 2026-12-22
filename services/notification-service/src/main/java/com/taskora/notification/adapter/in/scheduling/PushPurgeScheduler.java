package com.taskora.notification.adapter.in.scheduling;

import com.taskora.notification.application.port.in.PurgePushDeliveriesUseCase;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/** Purge horaire de la file ; la première passe a lieu 10 minutes après le démarrage. */
public final class PushPurgeScheduler implements SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(PushPurgeScheduler.class);
  private static final Duration FIRST = Duration.ofMinutes(10);
  private static final Duration INTERVAL = Duration.ofHours(1);

  private final PurgePushDeliveriesUseCase purge;
  private @Nullable ScheduledExecutorService ticks;

  /**
   * Crée la planification.
   *
   * @param purge purge
   */
  public PushPurgeScheduler(PurgePushDeliveriesUseCase purge) {
    this.purge = purge;
  }

  @Override
  public synchronized void start() {
    if (ticks != null) {
      return;
    }
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("push-purge").daemon(true).factory());
    scheduler.scheduleWithFixedDelay(
        this::pass, FIRST.toSeconds(), INTERVAL.toSeconds(), TimeUnit.SECONDS);
    ticks = scheduler;
  }

  private void pass() {
    try {
      purge.purge();
    } catch (RuntimeException e) {
      LOG.warn("purge de la file push en échec : {}", e.getClass().getSimpleName());
    }
  }

  @Override
  public synchronized void stop() {
    ScheduledExecutorService scheduler = ticks;
    if (scheduler != null) {
      scheduler.shutdownNow();
      ticks = null;
    }
  }

  @Override
  public synchronized boolean isRunning() {
    return ticks != null;
  }
}
