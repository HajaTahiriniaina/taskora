package com.taskora.notification.domain.model;

import java.time.ZoneId;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Représentation JSON d'une notification ({@code Presenter::notification}). L'ordre des composants
 * est celui des membres JSON.
 *
 * @param id identifiant
 * @param type type
 * @param message texte
 * @param read lue
 * @param actor acteur
 * @param boardId tableau
 * @param boardTitle titre du tableau
 * @param cardId carte
 * @param createdAt date ATOM au décalage de Paris (heure ambiguë : le plus récent, N-ADR-8)
 */
public record NotificationView(
    int id,
    String type,
    String message,
    boolean read,
    @Nullable UserSummary actor,
    @Nullable Integer boardId,
    @Nullable String boardTitle,
    @Nullable Integer cardId,
    String createdAt) {

  /**
   * Construit la représentation.
   *
   * @param row ligne
   * @param zone fuseau de l'historique
   * @return représentation
   */
  public static NotificationView of(NotificationRow row, ZoneId zone) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
