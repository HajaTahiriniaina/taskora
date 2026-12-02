package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Page d'historique.
 *
 * @param items entrées, de la plus récente à la plus ancienne
 * @param hasMore des entrées plus anciennes existent
 */
public record ActivityPageView(List<ActivityView> items, boolean hasMore) {}
