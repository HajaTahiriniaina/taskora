package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Membres mentionnés dans un commentaire ({@code MemberMentioned}, {@code HELD}) : auteur exclu,
 * sans doublon, id croissant, jamais vide.
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau
 * @param actorId auteur
 * @param cardId carte
 * @param commentId commentaire
 * @param mentionedUserIds membres mentionnés
 */
public record MemberMentioned(
    UUID eventId,
    Instant occurredAt,
    BoardId boardId,
    UserId actorId,
    CardId cardId,
    CommentId commentId,
    List<UserId> mentionedUserIds)
    implements DomainEvent {}
