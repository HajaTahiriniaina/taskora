/*
 * Copie de LegacyClock.java d'attachment-service
 * (services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/,
 * commit 41e7d047a5fa7b882beffd43dfb09ea484a22e8d), I-ADR-5 : copie plutôt que module partagé.
 * Différences : ligne package, implements LegacyClockPort (import, @Override et now()). Toute
 * correction est à reporter dans les copies (job import-quality).
 */

package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.LegacyClockPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Heure murale des colonnes {@code DATETIME} (B-ADR-11) : écrites et lues en {@code Europe/Paris}
 * (sauf {@code card.due_date}, UTC, T2), secondes entières, heure ambiguë d'octobre → décalage le
 * plus tardif ({@code +01:00}, heure d'hiver), heure inexistante de mars → décalée vers l'avant
 * (comme PHP, mesuré le 15/12/2026 sur l'image {@code api}, voir {@code
 * docs/reviews/2026-12-15-board-heure-ambigue-octobre.md}).
 */
public class LegacyClock implements LegacyClockPort {
  /** Rétention de la corbeille ({@code Trash::RETENTION_DAYS}). */
  static final int PURGE_DAYS = 30;

  private final Clock clock;
  private final ZoneId zone;

  /**
   * Crée l'horloge.
   *
   * @param clock horloge injectée
   * @param zone fuseau historique ({@code LEGACY_ZONE}, {@code Europe/Paris})
   */
  public LegacyClock(Clock clock, ZoneId zone) {
    this.clock = clock;
    this.zone = zone;
  }

  /**
   * Heure murale courante, tronquée à la seconde.
   *
   * @return valeur à écrire
   */
  @Override
  public LocalDateTime nowWall() {
    return toWall(clock.instant());
  }

  /**
   * Instant courant.
   *
   * @return instant
   */
  @Override
  public Instant now() {
    return clock.instant();
  }

  /**
   * Instant → heure murale du fuseau historique, tronquée à la seconde.
   *
   * @param instant instant
   * @return valeur à écrire
   */
  @Override
  public LocalDateTime toWall(Instant instant) {
    return LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.SECONDS), zone);
  }

  /**
   * Heure murale lue → date exposée avec son décalage (ATOM).
   *
   * @param wall valeur lue
   * @return date avec décalage
   */
  @Override
  public OffsetDateTime fromWall(LocalDateTime wall) {
    return resolve(wall).toOffsetDateTime();
  }

  /**
   * Heure murale lue → date de Paris : heure ambiguë d'octobre → décalage le plus tardif (PHP lit
   * {@code 2026-10-25 02:30:00} en {@code +01:00}) ; heure inexistante de mars → vers l'avant.
   */
  private ZonedDateTime resolve(LocalDateTime wall) {
    return ZonedDateTime.of(wall.truncatedTo(ChronoUnit.SECONDS), zone).withLaterOffsetAtOverlap();
  }

  /**
   * Heure murale lue → instant.
   *
   * @param wall valeur lue
   * @return instant
   */
  @Override
  public Instant instantOf(LocalDateTime wall) {
    return fromWall(wall).toInstant();
  }

  /**
   * {@code card.due_date} lue (heure murale <b>UTC</b>, E31) → date exposée {@code …+00:00}.
   *
   * @param utcWall valeur lue
   * @return date au décalage {@code +00:00}
   */
  public static OffsetDateTime fromUtcWall(LocalDateTime utcWall) {
    return utcWall.truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC);
  }

  /**
   * Instant → valeur à écrire dans {@code card.due_date} (heure murale <b>UTC</b>, E31), tronquée à
   * la seconde.
   *
   * @param instant échéance reçue
   * @return valeur à écrire
   */
  public static LocalDateTime toUtcWall(Instant instant) {
    return LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
  }

  /**
   * {@code purgeAt} = {@code deletedAt} + 30 jours calendaires dans le fuseau historique ({@code
   * modify('+30 days')}) : la date lue est d'abord résolue ({@link #fromWall}), puis les 30 jours
   * sont ajoutés en gardant son décalage d'origine quand il reste valide (comme PHP).
   *
   * @param deletedAtWall {@code deleted_at} lu
   * @return date de purge avec décalage
   */
  public OffsetDateTime purgeAt(LocalDateTime deletedAtWall) {
    return resolve(deletedAtWall).plusDays(PURGE_DAYS).toOffsetDateTime();
  }

  /**
   * Mois courant dans le fuseau historique ({@code date('Y/m')} de PHP).
   *
   * @return mois
   */
  public YearMonth month() {
    return YearMonth.from(nowWall());
  }
}
