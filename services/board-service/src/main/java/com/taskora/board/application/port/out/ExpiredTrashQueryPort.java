package com.taskora.board.application.port.out;

import java.time.LocalDateTime;
import java.util.List;

/** Sélection des éléments échus : {@code deleted_at < bound}, par id croissant. */
public interface ExpiredTrashQueryPort {

  /**
   * Tableaux échus.
   *
   * @param bound seuil (strict)
   * @param afterId dernier id vu
   * @param limit taille du lot
   * @return identifiants
   */
  List<Integer> expiredBoards(LocalDateTime bound, int afterId, int limit);

  /**
   * Listes échues.
   *
   * @param bound seuil (strict)
   * @param afterId dernier id vu
   * @param limit taille du lot
   * @return identifiants
   */
  List<Integer> expiredLists(LocalDateTime bound, int afterId, int limit);

  /**
   * Cartes échues.
   *
   * @param bound seuil (strict)
   * @param afterId dernier id vu
   * @param limit taille du lot
   * @return identifiants
   */
  List<Integer> expiredCards(LocalDateTime bound, int afterId, int limit);
}
