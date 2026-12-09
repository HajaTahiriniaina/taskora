package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.PurgeLockPort;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Verrous de la purge planifiée (B-ADR-9, B-ADR-17 point 6) : verrou d'instance {@code
 * board.scheduler_lock} (nom {@code trash-purge}, table existante, aucune migration) puis verrou
 * nommé commun avec Symfony ({@link MariaDbNamedLock}). Dates en UTC tronquées à la microseconde.
 */
public class JdbcSchedulerLock implements PurgeLockPort {
  static final String NAME = "trash-purge";

  /** Durée maximale d'une passe : le verrou d'instance est prolongé entre les éléments. */
  static final Duration LOCK_DURATION = Duration.ofHours(1);

  private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

  private final JdbcClient jdbc;
  private final Clock clock;
  private final MariaDbNamedLock named;
  private final String owner;
  private @Nullable LocalDateTime lockedAt;

  /**
   * Crée les verrous.
   *
   * @param jdbc accès JDBC
   * @param clock horloge (UTC)
   * @param named verrou nommé commun
   */
  public JdbcSchedulerLock(JdbcClient jdbc, Clock clock, MariaDbNamedLock named) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.named = named;
    this.owner = hostName() + "-" + UUID.randomUUID();
  }

  private static String hostName() {
    try {
      return InetAddress.getLocalHost().getHostName();
    } catch (UnknownHostException | RuntimeException e) {
      return "board";
    }
  }

  private LocalDateTime now() {
    return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
  }

  @Override
  public synchronized boolean tryAcquireInstance() {
    jdbc.sql(
            "INSERT IGNORE INTO board.scheduler_lock (name, lock_until, locked_at, locked_by)"
                + " VALUES (?, ?, ?, '')")
        .param(NAME)
        .param(EPOCH)
        .param(EPOCH)
        .update();
    LocalDateTime now = now();
    int taken =
        jdbc.sql(
                "UPDATE board.scheduler_lock SET lock_until = ?, locked_at = ?, locked_by = ?"
                    + " WHERE name = ? AND lock_until < ?")
            .param(now.plus(LOCK_DURATION))
            .param(now)
            .param(owner)
            .param(NAME)
            .param(now)
            .update();
    if (taken == 1) {
      lockedAt = now;
      return true;
    }
    return false;
  }

  @Override
  public boolean tryAcquireGlobal() {
    return named.tryAcquire();
  }

  @Override
  public synchronized boolean stillHeld() {
    LocalDateTime acquired = lockedAt;
    if (acquired == null) {
      return false;
    }
    int extended =
        jdbc.sql(
                "UPDATE board.scheduler_lock SET lock_until = ?"
                    + " WHERE name = ? AND locked_by = ? AND locked_at = ?")
            .param(now().plus(LOCK_DURATION))
            .param(NAME)
            .param(owner)
            .param(acquired)
            .update();
    return extended == 1 && named.stillHeld();
  }

  @Override
  public synchronized void release() {
    try {
      named.release();
    } finally {
      LocalDateTime acquired = lockedAt;
      lockedAt = null;
      if (acquired != null) {
        jdbc.sql(
                "UPDATE board.scheduler_lock SET lock_until = ?"
                    + " WHERE name = ? AND locked_by = ? AND locked_at = ?")
            .param(EPOCH)
            .param(NAME)
            .param(owner)
            .param(acquired)
            .update();
      }
    }
  }
}
