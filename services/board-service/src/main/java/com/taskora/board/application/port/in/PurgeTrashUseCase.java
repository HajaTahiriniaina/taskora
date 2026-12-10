package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/** Suppression définitive d'un élément de la corbeille (SC-TRASH-005, 006, 016). */
public interface PurgeTrashUseCase {

  /**
   * Contrôles d'accès dans l'ordre de l'ordre de travail T5 §1.3, puis purge.
   *
   * @param caller appelant
   * @param card carte
   */
  void purgeCard(UserId caller, CardId card);

  /**
   * Comme {@link #purgeCard}, pour une liste et toutes ses cartes (E30).
   *
   * @param caller appelant
   * @param list liste
   */
  void purgeList(UserId caller, ListId list);

  /**
   * Tableau dans la corbeille, propriétaire seulement, avec tout son contenu (E30).
   *
   * @param caller appelant
   * @param board tableau
   */
  void purgeBoard(UserId caller, BoardId board);
}
