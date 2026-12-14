package com.taskora.notification.domain.model;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Règles du corps {@code NotificationRequested/v1} (NF10, C-NF10, EN9). */
public final class NotificationRequestedRules {

  private NotificationRequestedRules() {}

  /** Résultat du contrôle d'un corps. */
  public sealed interface Outcome {}

  /**
   * Corps accepté.
   *
   * @param eventId identifiant en minuscules
   * @param type type
   * @param actorId acteur
   * @param recipientIds destinataires tels que reçus (dédoublonnés plus tard)
   * @param message texte
   * @param boardId tableau
   * @param cardId carte
   */
  public record Accepted(
      String eventId,
      NotificationType type,
      @Nullable Long actorId,
      List<Long> recipientIds,
      String message,
      @Nullable Long boardId,
      @Nullable Long cardId)
      implements Outcome {}

  /**
   * Corps refusé (400).
   *
   * @param message message exact
   */
  public record Rejected(String message) implements Outcome {}

  /**
   * Contrôle le corps.
   *
   * @param body corps JSON décodé ({@code Map} pour un objet ; {@code Integer}, {@code Long},
   *     {@code BigInteger} pour les entiers ; {@code Double} pour les flottants)
   * @return résultat
   */
  public static Outcome validate(@Nullable Object body) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
