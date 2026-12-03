package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Analyse du champ {@code dueDate} d'un {@code PATCH /api/cards/{id}} (E8, E31, B-ADR-11).
 *
 * <p>Valeur « falsy » de PHP ({@code null}, {@code ""}, {@code "0"}, {@code 0}, {@code false}, …) →
 * échéance retirée. Chaîne ISO 8601 {@code YYYY-MM-DD} ou {@code YYYY-MM-DDTHH:MM[:SS[.fraction]]}
 * suivie de {@code Z} ou {@code ±HH:MM} (sans zone : UTC) → instant. Toute autre valeur → {@link
 * com.taskora.board.domain.exception.ValidationException} {@code Date invalide.}
 *
 * @param instant instant demandé, ou {@code null} pour retirer l'échéance
 */
public record DueDateInput(@Nullable Instant instant) {
  private static final Pattern ISO =
      Pattern.compile(
          "([0-9]{4})-([0-9]{2})-([0-9]{2})"
              + "(?:T([0-9]{2}):([0-9]{2})(?::([0-9]{2})(?:\\.[0-9]+)?)?"
              + "(Z|[+-][0-9]{2}:[0-9]{2})?)?");

  /**
   * Analyse la valeur JSON décodée.
   *
   * @param raw valeur de {@code dueDate} (chaîne, nombre, booléen, liste, objet ou {@code null})
   * @return échéance demandée
   * @throws com.taskora.board.domain.exception.ValidationException {@code Date invalide.}
   */
  public static DueDateInput parse(@Nullable Object raw) {
    if (PhpValues.isFalsy(raw)) {
      return new DueDateInput(null);
    }
    if (!(raw instanceof String text)) {
      throw invalid();
    }
    Matcher m = ISO.matcher(text);
    if (!m.matches()) {
      throw invalid();
    }
    String zone = m.group(7);
    if (m.group(4) == null && text.length() != 10) {
      throw invalid();
    }
    try {
      LocalDateTime wall =
          LocalDateTime.of(
              number(m, 1), number(m, 2), number(m, 3), number(m, 4), number(m, 5), number(m, 6));
      ZoneOffset offset = zone == null ? ZoneOffset.UTC : ZoneOffset.of(zone);
      return new DueDateInput(wall.toInstant(offset));
    } catch (DateTimeException e) {
      throw invalid();
    }
  }

  /** Groupe numérique de l'expression, 0 s'il est absent (heure, minute, seconde). */
  private static int number(Matcher m, int group) {
    String digits = m.group(group);
    return digits == null ? 0 : Integer.parseInt(digits);
  }

  private static ValidationException invalid() {
    return new ValidationException(DomainMessages.INVALID_DATE);
  }

  /**
   * Vrai si l'échéance doit être retirée.
   *
   * @return vrai pour une valeur « falsy »
   */
  public boolean isRemoval() {
    return instant == null;
  }

  /**
   * Heure murale UTC de l'instant, telle qu'écrite dans {@code card.due_date} (E31) ; la fraction
   * de seconde est ignorée.
   *
   * @return valeur à écrire
   * @throws IllegalStateException pour un retrait
   */
  public LocalDateTime utcWall() {
    Instant value = instant;
    if (value == null) {
      throw new IllegalStateException("retrait d'échéance : aucune valeur à écrire");
    }
    return LocalDateTime.ofInstant(value.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
  }
}
