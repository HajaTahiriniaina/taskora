package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.PurgePushDeliveriesUseCase;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort;
import com.taskora.notification.application.port.out.SchedulerLockPort;
import java.time.Clock;
import java.time.Duration;

/** Purge des lignes terminées depuis plus de 7 jours, sous verrou (N-ADR-6 point 6). */
public final class PushPurgeService implements PurgePushDeliveriesUseCase {
  private static final String LOCK = "push-delivery-purge";
  private static final Duration LOCK_DURATION = Duration.ofMinutes(10);
  private static final Duration RETENTION = Duration.ofDays(7);

  private final PushDeliveryQueuePort queue;
  private final SchedulerLockPort schedulerLock;
  private final Clock clock;

  /**
   * Crée la purge.
   *
   * @param queue file
   * @param schedulerLock verrou de planification
   * @param clock horloge
   */
  public PushPurgeService(
      PushDeliveryQueuePort queue, SchedulerLockPort schedulerLock, Clock clock) {
    this.queue = queue;
    this.schedulerLock = schedulerLock;
    this.clock = clock;
  }

  @Override
  public int purge() {
    if (!schedulerLock.tryLock(LOCK, LOCK_DURATION)) {
      return 0;
    }
    try {
      return queue.deleteFinishedBefore(clock.instant().minus(RETENTION));
    } finally {
      schedulerLock.unlock(LOCK);
    }
  }
}
