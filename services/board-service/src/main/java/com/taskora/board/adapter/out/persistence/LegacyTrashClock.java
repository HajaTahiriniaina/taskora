package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashClockPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * Horloge de la purge sur {@link LegacyClock} (B-ADR-11, B-ADR-17 point 5) : le seuil de la purge
 * planifiée est celui de {@code Trash::purgeExpired} ({@code new DateTimeImmutable("-30 days")} en
 * heure murale de Paris), prouvé égal par l'oracle {@code t5-threshold.json}.
 */
public class LegacyTrashClock implements TrashClockPort {
  private final LegacyClock legacy;
  private final Clock clock;

  /**
   * Crée l'horloge.
   *
   * @param legacy conversions heure murale de Paris
   * @param clock horloge injectée
   */
  public LegacyTrashClock(LegacyClock legacy, Clock clock) {
    this.legacy = legacy;
    this.clock = clock;
  }

  @Override
  public Instant now() {
    return clock.instant();
  }

  /**
   * Heure murale de Paris de l'instant courant, tronquée à la seconde, moins 30 jours calendaires ;
   * une heure inexistante (changement d'heure de mars) est décalée vers l'avant, une heure ambiguë
   * (octobre) reste inchangée : le comportement de {@code ZonedDateTime.of(local, zone)}, repris
   * par {@link LegacyClock#fromWall}.
   */
  @Override
  public LocalDateTime purgeBound() {
    LocalDateTime wall = legacy.toWall(clock.instant()).minusDays(LegacyClock.PURGE_DAYS);
    return legacy.fromWall(wall).toLocalDateTime();
  }
}
