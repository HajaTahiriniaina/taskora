package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardFilter;

/**
 * Paramètres déjà analysés d'une page de cartes d'une liste.
 *
 * @param offset décalage, ≥ 0
 * @param limit taille de page, dans [1, 200]
 * @param filter filtres
 */
public record CardPageRequest(long offset, int limit, CardFilter filter) {}
