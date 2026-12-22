package com.taskora.imports.application.port.out;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/** Heure murale des colonnes {@code DATETIME} de {@code taskora} (I-ADR-5). */
public interface LegacyClockPort {
  /**
   * Heure murale courante, tronquée à la seconde.
   *
   * @return valeur à écrire
   */
  LocalDateTime nowWall();

  /**
   * Instant courant.
   *
   * @return instant
   */
  Instant now();

  /**
   * Instant vers heure murale.
   *
   * @param instant instant
   * @return valeur à écrire
   */
  LocalDateTime toWall(Instant instant);

  /**
   * Heure murale lue vers date avec décalage.
   *
   * @param wall valeur lue
   * @return date avec décalage
   */
  OffsetDateTime fromWall(LocalDateTime wall);

  /**
   * Heure murale lue vers instant.
   *
   * @param wall valeur lue
   * @return instant
   */
  Instant instantOf(LocalDateTime wall);
}
