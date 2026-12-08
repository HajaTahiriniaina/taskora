package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Commentaire posté par board-service ({@code CommentPosted}, board-service.internal.yaml, {@code
 * HELD}) : ni contenu, ni nom de fichier, ni clé.
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau
 * @param actorId auteur
 * @param cardId carte
 * @param commentId commentaire
 * @param attachmentIds pièces jointes créées, ordre de création
 */
public record CommentPosted(
    UUID eventId,
    Instant occurredAt,
    BoardId boardId,
    UserId actorId,
    CardId cardId,
    CommentId commentId,
    List<Integer> attachmentIds)
    implements DomainEvent {}
