/*
 * À copier de LegacyClock.java d'attachment-service
 * (services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/),
 * N-ADR-8. Squelette de BackTesteur.
 */

package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.LegacyClockPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

/** Heure murale des colonnes {@code DATETIME}. */
public class LegacyClock implements LegacyClockPort {
  private final Clock clock;
  private final ZoneId zone;

  /**
   * Crée l'horloge.
   *
   * @param clock horloge injectée
   * @param zone fuseau historique
   */
  public LegacyClock(Clock clock, ZoneId zone) {
    this.clock = clock;
    this.zone = zone;
  }

  @Override
  public LocalDateTime nowWall() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public LocalDateTime toWall(Instant instant) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public OffsetDateTime fromWall(LocalDateTime wall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Instant instantOf(LocalDateTime wall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code card.due_date} lue (heure murale UTC).
   *
   * @param utcWall valeur lue
   * @return date au décalage {@code +00:00}
   */
  public static OffsetDateTime fromUtcWall(LocalDateTime utcWall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Instant vers {@code card.due_date}.
   *
   * @param instant échéance
   * @return valeur à écrire
   */
  public static LocalDateTime toUtcWall(Instant instant) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code deletedAt} + 30 jours calendaires.
   *
   * @param deletedAtWall {@code deleted_at} lu
   * @return date de purge
   */
  public OffsetDateTime purgeAt(LocalDateTime deletedAtWall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Mois courant dans le fuseau historique.
   *
   * @return mois
   */
  public YearMonth month() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
