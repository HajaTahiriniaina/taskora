package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.ArchiveSearch;

/**
 * Paramètres déjà analysés des archives.
 *
 * @param offset décalage, ≥ 0
 * @param search recherche
 */
public record ArchivedCardsRequest(long offset, ArchiveSearch search) {}
