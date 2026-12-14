package com.taskora.notification.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Charge utile Web Push ({@code Notifier::notify} et {@code PushController::test}).
 *
 * @param title titre
 * @param body texte
 * @param url page ouverte par la bannière
 * @param tag étiquette de remplacement
 * @param type type, nul pour la notification de test
 */
public record PushPayload(
    String title, String body, String url, String tag, @Nullable String type) {

  /**
   * Charge utile d'une notification.
   *
   * @param type type
   * @param message texte
   * @param boardId tableau
   * @param boardTitle titre du tableau, non nul si {@code boardId} est présent
   * @param cardId carte
   * @return charge utile
   */
  public static PushPayload of(
      NotificationType type,
      String message,
      @Nullable Integer boardId,
      @Nullable String boardTitle,
      @Nullable Integer cardId) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Charge utile de la notification de test.
   *
   * @return charge utile sans type
   */
  public static PushPayload test() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Encodage identique à {@code json_encode} de Symfony : barres obliques non échappées pour une
   * notification, échappées pour la notification de test (N-ADR-4 point 3).
   *
   * @return texte JSON
   */
  public String json() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
