package com.taskora.notification.application.port.out;

import java.time.Duration;

/** Verrou {@code notification.scheduler_lock} (lot B, proposition). */
public interface SchedulerLockPort {
  /** Faux si le verrou est tenu. */
  boolean tryLock(String name, Duration atMost);

  void unlock(String name);
}
