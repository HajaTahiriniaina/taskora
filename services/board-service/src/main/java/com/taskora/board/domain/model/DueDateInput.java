package com.taskora.board.domain.model;

import java.time.Instant;
import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Analyse du champ {@code dueDate} d'un {@code PATCH /api/cards/{id}} (E8, E31, B-ADR-11).
 *
 * <p>Valeur « falsy » de PHP ({@code null}, {@code ""}, {@code "0"}, {@code 0}, {@code false}, …) →
 * échéance retirée. Chaîne ISO 8601 {@code YYYY-MM-DD} ou {@code YYYY-MM-DDTHH:MM[:SS[.fraction]]}
 * suivie de {@code Z} ou {@code ±HH:MM} (sans zone : UTC) → instant. Toute autre valeur → {@link
 * com.taskora.board.domain.exception.ValidationException} {@code Date invalide.}
 *
 * <p>Squelette (BackTesteur) : corps à écrire par BackCodeur.
 *
 * @param instant instant demandé, ou {@code null} pour retirer l'échéance
 */
public record DueDateInput(@Nullable Instant instant) {

  /**
   * Analyse la valeur JSON décodée.
   *
   * @param raw valeur de {@code dueDate} (chaîne, nombre, booléen, liste, objet ou {@code null})
   * @return échéance demandée
   * @throws com.taskora.board.domain.exception.ValidationException {@code Date invalide.}
   */
  public static DueDateInput parse(@Nullable Object raw) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Vrai si l'échéance doit être retirée.
   *
   * @return vrai pour une valeur « falsy »
   */
  public boolean isRemoval() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Heure murale UTC de l'instant, telle qu'écrite dans {@code card.due_date} (E31) ; la fraction
   * de seconde est ignorée.
   *
   * @return valeur à écrire
   * @throws IllegalStateException pour un retrait
   */
  public LocalDateTime utcWall() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
