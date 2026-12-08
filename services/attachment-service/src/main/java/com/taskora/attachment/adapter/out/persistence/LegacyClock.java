package com.taskora.attachment.adapter.out.persistence;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * Heure murale des colonnes {@code DATETIME} (B-ADR-11). Copie prévue de {@code
 * services/board-service/src/main/java/com/taskora/board/adapter/out/persistence/LegacyClock.java}
 * (A-ATT-5), mention d'origine à reprendre par BackCodeur ; ajout : {@link #month()} (préfixe
 * {@code AAAA/MM} des clés, {@code date('Y/m')}).
 */
public class LegacyClock {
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
  public LocalDateTime nowWall() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Instant → heure murale du fuseau historique, tronquée à la seconde.
   *
   * @param instant instant
   * @return valeur à écrire
   */
  public LocalDateTime toWall(Instant instant) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Heure murale lue → date avec décalage (heure ambiguë : décalage le plus ancien ; inexistante :
   * vers l'avant).
   *
   * @param wall valeur lue
   * @return date avec décalage
   */
  public OffsetDateTime fromWall(LocalDateTime wall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Heure murale lue → instant.
   *
   * @param wall valeur lue
   * @return instant
   */
  public Instant instantOf(LocalDateTime wall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Heure murale UTC lue → date {@code …+00:00}.
   *
   * @param utcWall valeur lue
   * @return date au décalage {@code +00:00}
   */
  public static OffsetDateTime fromUtcWall(LocalDateTime utcWall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Instant → heure murale UTC, tronquée à la seconde.
   *
   * @param instant instant
   * @return valeur à écrire
   */
  public static LocalDateTime toUtcWall(Instant instant) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code deletedAt} + 30 jours calendaires dans le fuseau historique.
   *
   * @param deletedAtWall {@code deleted_at} lu
   * @return date de purge avec décalage
   */
  public OffsetDateTime purgeAt(LocalDateTime deletedAtWall) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Mois courant dans le fuseau historique ({@code date('Y/m')} de PHP).
   *
   * @return mois
   */
  public YearMonth month() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
