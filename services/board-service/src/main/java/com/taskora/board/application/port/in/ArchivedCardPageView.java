package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Page d'archives (schéma {@code ArchivedCardPage}).
 *
 * @param items cartes de la page (30 au plus)
 * @param total cartes archivées correspondant à la recherche
 * @param hasMore {@code offset + items.size() < total}
 */
public record ArchivedCardPageView(List<ArchivedCardView> items, long total, boolean hasMore) {}
