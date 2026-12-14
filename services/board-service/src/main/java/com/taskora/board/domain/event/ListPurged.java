package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Liste supprimée définitivement avec ses cartes ({@code ListPurged}, {@code HELD}).
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau
 * @param actorId auteur ({@code null} pour la purge planifiée)
 * @param listId liste
 * @param cardCount cartes emportées (toutes, E30)
 * @param trigger déclencheur
 */
public record ListPurged(
    UUID eventId,
    Instant occurredAt,
    BoardId boardId,
    @Nullable UserId actorId,
    ListId listId,
    int cardCount,
    PurgeTrigger trigger)
    implements DomainEvent {}
