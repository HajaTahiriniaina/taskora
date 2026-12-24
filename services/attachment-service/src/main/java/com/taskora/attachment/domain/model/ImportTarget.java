package com.taskora.attachment.domain.model;

/**
 * Cible d'une copie Trello, lue dans les en-têtes (I-ADR-15).
 *
 * @param fileId ligne de la file d'import ({@code Idempotency-Key})
 * @param boardId tableau
 * @param cardId carte
 * @param trelloId identifiant Trello de la pièce jointe (24 caractères hexadécimaux)
 */
public record ImportTarget(int fileId, int boardId, int cardId, String trelloId) {}
