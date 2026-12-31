package com.taskora.board.domain.event;

import com.taskora.board.domain.model.BoardId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Clés de stockage à supprimer ({@code StorageKeysReleased}, destination {@code symfony-storage},
 * {@code PENDING}) : 1 à 5 000 clés distinctes par message.
 *
 * @param eventId identifiant unique
 * @param occurredAt instant
 * @param boardId tableau de la purge ou du commentaire supprimé
 * @param keys clés
 */
public record StorageKeysReleased(
    UUID eventId, Instant occurredAt, BoardId boardId, List<String> keys) {}
