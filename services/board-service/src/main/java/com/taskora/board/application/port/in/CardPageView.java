package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Page de cartes (schéma {@code CardPage}).
 *
 * @param items cartes de la page
 * @param total cartes correspondant aux filtres
 * @param offset décalage demandé (≥ 0)
 * @param hasMore {@code offset + items.size() < total}
 */
public record CardPageView(List<CardView> items, long total, long offset, boolean hasMore) {}
