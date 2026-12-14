package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/** Requêtes d'accès autonomes de la suppression définitive, hors transaction. */
public interface TrashAccessQueryPort {

  /**
   * Accès à une carte.
   *
   * @param id carte
   * @param caller appelant
   * @return vue d'accès
   */
  TrashAccessView card(CardId id, UserId caller);

  /**
   * Accès à une liste.
   *
   * @param id liste
   * @param caller appelant
   * @return vue d'accès
   */
  TrashAccessView list(ListId id, UserId caller);

  /**
   * Accès à un tableau.
   *
   * @param id tableau
   * @param caller appelant
   * @return vue d'accès
   */
  TrashAccessView board(BoardId id, UserId caller);
}
