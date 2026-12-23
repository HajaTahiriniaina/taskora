package com.taskora.notification.application.port.out;

import java.time.Duration;

/** Verrou {@code notification.scheduler_lock} (lot B). */
public interface SchedulerLockPort {
  /**
   * Prend le verrou.
   *
   * @param name nom
   * @param atMost durée maximale
   * @return faux si le verrou est tenu
   */
  boolean tryLock(String name, Duration atMost);

  /**
   * Rend le verrou pris par cette instance.
   *
   * @param name nom
   */
  void unlock(String name);
}
