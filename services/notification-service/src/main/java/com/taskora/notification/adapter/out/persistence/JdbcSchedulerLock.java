package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.SchedulerLockPort;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Verrou {@code notification.scheduler_lock} (N-ADR-6 point 6), dates en UTC. Le nom d'instance est
 * aléatoire : aucune donnée de la machine.
 */
public final class JdbcSchedulerLock implements SchedulerLockPort {
  private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

  private final JdbcClient jdbc;
  private final Clock clock;
  private final String owner = "notification-" + UUID.randomUUID();

  /**
   * Crée le verrou.
   *
   * @param jdbc client JDBC
   * @param clock horloge
   */
  public JdbcSchedulerLock(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public boolean tryLock(String name, Duration atMost) {
    jdbc.sql(
            "INSERT IGNORE INTO notification.scheduler_lock (name, lock_until, locked_at,"
                + " locked_by) VALUES (?, ?, ?, '')")
        .param(name)
        .param(EPOCH)
        .param(EPOCH)
        .update();
    LocalDateTime now = now();
    return jdbc.sql(
                "UPDATE notification.scheduler_lock SET lock_until = ?, locked_at = ?,"
                    + " locked_by = ? WHERE name = ? AND lock_until <= ?")
            .param(now.plus(atMost))
            .param(now)
            .param(owner)
            .param(name)
            .param(now)
            .update()
        == 1;
  }

  @Override
  public void unlock(String name) {
    jdbc.sql(
            "UPDATE notification.scheduler_lock SET lock_until = ?"
                + " WHERE name = ? AND locked_by = ?")
        .param(now())
        .param(name)
        .param(owner)
        .update();
  }

  private LocalDateTime now() {
    return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
  }
}
