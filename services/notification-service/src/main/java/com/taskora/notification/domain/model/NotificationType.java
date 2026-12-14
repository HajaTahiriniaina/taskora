package com.taskora.notification.domain.model;

import java.util.Locale;

/** Les sept types de notification de Symfony ({@code InternalNotificationController::TYPES}). */
public enum NotificationType {
  BOARD_INVITE,
  MEMBER_JOINED,
  MEMBER_REMOVED,
  CARD_ASSIGNED,
  CARD_MOVED,
  CARD_DUE,
  CARD_COMMENT;

  /**
   * Valeur stockée et exposée ({@code board_invite}…).
   *
   * @return valeur
   */
  public String value() {
    return name().toLowerCase(Locale.ROOT);
  }
}
