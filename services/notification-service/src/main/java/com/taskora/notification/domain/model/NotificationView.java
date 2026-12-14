package com.taskora.notification.domain.model;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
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

  /** {@code DateTimeInterface::ATOM} : le décalage nul s'écrit {@code +00:00}. */
  private static final DateTimeFormatter ATOM =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

  /**
   * Construit la représentation.
   *
   * @param row ligne
   * @param zone fuseau de l'historique
   * @return représentation
   */
  public static NotificationView of(NotificationRow row, ZoneId zone) {
    // Heure inexistante : décalée en avant ; heure ambiguë : décalage le plus récent (C-NF17).
    String createdAt =
        ZonedDateTime.of(row.createdAt(), zone).withLaterOffsetAtOverlap().format(ATOM);
    return new NotificationView(
        row.id(),
        row.type(),
        row.message(),
        row.read(),
        row.actor(),
        row.boardId(),
        row.boardTitle(),
        row.cardId(),
        createdAt);
  }
}
