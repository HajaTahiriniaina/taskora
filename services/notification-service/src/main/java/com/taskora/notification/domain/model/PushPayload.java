package com.taskora.notification.domain.model;

import java.util.LinkedHashMap;
import java.util.Map;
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

  private static final String APP_TITLE = "Taskora";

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
    String url = "/boards";
    if (boardId != null) {
      url = "/boards/" + boardId + (cardId == null ? "" : "?card=" + cardId);
    }
    return new PushPayload(
        boardId == null || boardTitle == null ? APP_TITLE : boardTitle,
        message,
        url,
        cardId == null ? type.value() : "card-" + cardId,
        type.value());
  }

  /**
   * Charge utile de la notification de test.
   *
   * @return charge utile sans type
   */
  public static PushPayload test() {
    return new PushPayload(
        APP_TITLE, "Les notifications sont activées sur cet appareil 🎉", "/profile", "test", null);
  }

  /**
   * Encodage identique à {@code json_encode} de Symfony : barres obliques non échappées pour une
   * notification, échappées pour la notification de test (N-ADR-4 point 3).
   *
   * @return texte JSON
   */
  public String json() {
    Map<String, Object> members = new LinkedHashMap<>();
    members.put("title", title);
    members.put("body", body);
    members.put("url", url);
    members.put("tag", tag);
    if (type != null) {
      members.put("type", type);
    }
    return PhpPushJson.encode(members, type != null);
  }
}
