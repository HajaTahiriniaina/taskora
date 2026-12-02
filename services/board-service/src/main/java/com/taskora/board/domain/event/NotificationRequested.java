package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.util.List;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Notification déjà composée, livrée par l'outbox à {@code POST /internal/notifications} (schéma
 * {@code NotificationRequested}, destination {@code symfony-notifications}).
 *
 * @param eventId identifiant unique (idempotence côté Symfony)
 * @param type type
 * @param actorId auteur, ou {@code null} (« Quelqu'un »)
 * @param recipientIds destinataires (1 à 500)
 * @param message texte exact (500 caractères au plus)
 * @param boardId tableau, ou {@code null} ({@code member_removed})
 * @param cardId carte concernée ({@code card_assigned}, {@code card_moved}, {@code card_due}), ou
 *     {@code null} ; absente de la charge quand elle est {@code null}
 */
public record NotificationRequested(
    UUID eventId,
    NotificationType type,
    @Nullable UserId actorId,
    List<UserId> recipientIds,
    String message,
    @Nullable BoardId boardId,
    @Nullable CardId cardId) {

  /**
   * Notification sans carte (tranche T1 : invitation, arrivée, retrait).
   *
   * @param eventId identifiant unique
   * @param type type
   * @param actorId auteur, ou {@code null}
   * @param recipientIds destinataires
   * @param message texte exact
   * @param boardId tableau, ou {@code null}
   */
  public NotificationRequested(
      UUID eventId,
      NotificationType type,
      @Nullable UserId actorId,
      List<UserId> recipientIds,
      String message,
      @Nullable BoardId boardId) {
    this(eventId, type, actorId, recipientIds, message, boardId, null);
  }
}
