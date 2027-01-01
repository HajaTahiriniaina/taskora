package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Copie complète d'un tableau, lue à un seul instant (schéma {@code BoardSnapshot}).
 *
 * @param board coquille, telle que {@link GetBoardQuery} la rend à ce lecteur
 * @param cards fiches, telles que {@link GetCardQuery} les rend : cartes ouvertes des listes
 *     ouvertes, ordre des listes puis des positions
 */
public record BoardCopyView(BoardView board, List<CardDetailView> cards) {}
