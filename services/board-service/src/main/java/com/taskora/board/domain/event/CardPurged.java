package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Carte supprimée définitivement ({@code CardPurged}, {@code HELD}).
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau
 * @param actorId auteur ({@code null} pour la purge planifiée)
 * @param cardId carte
 * @param trigger déclencheur
 */
public record CardPurged(
    UUID eventId,
    Instant occurredAt,
    BoardId boardId,
    @Nullable UserId actorId,
    CardId cardId,
    PurgeTrigger trigger)
    implements DomainEvent {}
