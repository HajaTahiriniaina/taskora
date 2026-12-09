package com.taskora.board.application.port.out;

import java.time.Instant;
import java.time.LocalDateTime;

/** Horloge de la purge (B-ADR-11, B-ADR-17 point 5). */
public interface TrashClockPort {

  /**
   * Instant courant.
   *
   * @return instant
   */
  Instant now();

  /**
   * Seuil de la purge planifiée : heure murale de Paris de l'instant courant tronqué à la seconde,
   * moins 30 jours calendaires, ajustée par les règles du fuseau (heure inexistante décalée vers
   * l'avant, heure ambiguë inchangée) : le seuil de {@code Trash::purgeExpired}.
   *
   * @return seuil, à comparer strictement à {@code deleted_at}
   */
  LocalDateTime purgeBound();
}
