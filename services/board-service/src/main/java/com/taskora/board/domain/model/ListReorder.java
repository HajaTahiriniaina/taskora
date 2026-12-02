package com.taskora.board.domain.model;

import java.util.List;

/**
 * Réordonnancement des listes (contrat {@code reorderLists}, SC-LIST-003, SC-LIST-011, E29) : Java
 * pur. Pour chaque liste <b>ouverte</b> dont l'id figure dans {@code ids}, la position devient
 * l'indice de sa <b>première</b> occurrence ; les identifiants inconnus ou étrangers sont ignorés
 * mais occupent leur indice ; les listes absentes de {@code ids} gardent leur position (un doublon
 * de position est alors possible, l'affichage trie par {@code position, id}).
 *
 * <p>Squelette (BackTesteur) : corps à écrire par BackCodeur ; la signature publique ne change pas
 * sans être rapportée.
 */
public final class ListReorder {
  private ListReorder() {}

  /**
   * Liste ouverte du tableau.
   *
   * @param id identifiant
   * @param position position actuelle
   */
  public record OpenList(int id, int position) {}

  /**
   * Position à écrire.
   *
   * @param listId identifiant de la liste
   * @param newPosition nouvelle position (différente de l'actuelle)
   */
  public record Change(int listId, int newPosition) {}

  /**
   * Calcule les positions à écrire.
   *
   * @param openLists listes ouvertes du tableau (ni archivées ni dans la corbeille)
   * @param ids identifiants reçus, déjà convertis comme {@code intval} de PHP
   * @return les seules listes dont la position change, triées par identifiant croissant ; vide si
   *     rien ne change
   */
  public static List<Change> compute(List<OpenList> openLists, List<Integer> ids) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
