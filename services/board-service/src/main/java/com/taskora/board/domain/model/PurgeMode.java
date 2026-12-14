package com.taskora.board.domain.model;

import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Façon de purger (B-ADR-17 point 1). */
public enum PurgeMode {
  /** Route {@code DELETE /api/trash/…} : l'élément doit être lui-même dans la corbeille. */
  USER,
  /** Purge planifiée : {@code deleted_at} strictement antérieur au seuil. */
  SCHEDULE;

  /**
   * Un élément de {@code deleted_at} donné peut-il être purgé ? {@code USER} : dans la corbeille
   * ({@code deletedAt} non nul) ; {@code SCHEDULE} : {@code deletedAt < bound}, comparaison stricte
   * sur l'heure murale (Symfony : {@code deletedAt < :d}).
   *
   * @param deletedAt {@code deleted_at} relu sous verrou, ou {@code null}
   * @param bound seuil de la purge planifiée (ignoré en mode {@code USER})
   * @return vrai si l'élément doit être purgé
   */
  public boolean purgeable(@Nullable LocalDateTime deletedAt, LocalDateTime bound) {
    if (deletedAt == null) {
      return false;
    }
    return this == USER || deletedAt.isBefore(bound);
  }
}
