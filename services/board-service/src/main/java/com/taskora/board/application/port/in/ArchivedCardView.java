package com.taskora.board.application.port.in;

/**
 * Carte archivée (schéma {@code ArchivedCard}).
 *
 * @param card carte
 * @param listTitle titre de sa liste
 */
public record ArchivedCardView(CardView card, String listTitle) {}
