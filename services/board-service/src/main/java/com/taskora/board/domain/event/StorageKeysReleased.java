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
 * @param boardId tableau de la purge ou du commentaire supprimé ; {@link #NO_BOARD} pour les
 *     fichiers orphelins. Rangé dans {@code aggregate_id}, jamais envoyé (contrat : {@code
 *     eventId}, {@code keys})
 * @param keys clés
 */
public record StorageKeysReleased(
    UUID eventId, Instant occurredAt, BoardId boardId, List<String> keys) {
  /** Fichiers orphelins (SC-TRASH-025) : aucun tableau ne les cite ; aucun tableau n'a l'id 0. */
  public static final BoardId NO_BOARD = new BoardId(0);
}
