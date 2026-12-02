package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Corbeille d'un tableau (schéma {@code BoardTrash}).
 *
 * @param lists listes dans la corbeille, {@code deletedAt} décroissant puis {@code id}
 * @param cards cartes elles-mêmes dans la corbeille (300 au plus), même ordre
 */
public record BoardTrashView(List<TrashedListView> lists, List<TrashedCardView> cards) {
  /** Durée de conservation ({@code Trash::RETENTION_DAYS}). */
  public static final int RETENTION_DAYS = 30;

  /** Nombre maximal de cartes listées. */
  public static final int MAX_CARDS = 300;
}
