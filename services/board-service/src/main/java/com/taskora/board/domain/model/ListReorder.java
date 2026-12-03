package com.taskora.board.domain.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Réordonnancement des listes (contrat {@code reorderLists}, SC-LIST-003, SC-LIST-011, E29) : Java
 * pur. Pour chaque liste <b>ouverte</b> dont l'id figure dans {@code ids}, la position devient
 * l'indice de sa <b>première</b> occurrence ; les identifiants inconnus ou étrangers sont ignorés
 * mais occupent leur indice ; les listes absentes de {@code ids} gardent leur position (un doublon
 * de position est alors possible, l'affichage trie par {@code position, id}).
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
    Map<Integer, Integer> current = new HashMap<>();
    for (OpenList list : openLists) {
      current.put(list.id(), list.position());
    }
    // Première occurrence seulement (array_search) ; un identifiant inconnu consomme quand même
    // son indice.
    Map<Integer, Integer> wanted = new TreeMap<>();
    for (int index = 0; index < ids.size(); index++) {
      Integer id = ids.get(index);
      if (current.containsKey(id)) {
        wanted.putIfAbsent(id, index);
      }
    }
    List<Change> changes = new ArrayList<>();
    for (Map.Entry<Integer, Integer> entry : wanted.entrySet()) {
      Integer position = current.get(entry.getKey());
      if (position == null || position.intValue() != entry.getValue()) {
        changes.add(new Change(entry.getKey(), entry.getValue()));
      }
    }
    return changes;
  }
}
