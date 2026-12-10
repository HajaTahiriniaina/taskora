package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Tableau supprimé définitivement avec tout son contenu ({@code BoardPurged}, {@code HELD}).
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau
 * @param actorId auteur ({@code null} pour la purge planifiée)
 * @param listCount listes emportées
 * @param cardCount cartes emportées
 * @param trigger déclencheur
 */
public record BoardPurged(
    UUID eventId,
    Instant occurredAt,
    BoardId boardId,
    @Nullable UserId actorId,
    int listCount,
    int cardCount,
    PurgeTrigger trigger)
    implements DomainEvent {}
