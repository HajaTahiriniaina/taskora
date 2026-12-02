package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;

/** Corbeille d'un tableau : listes et cartes (SC-TRASH-001, 002, 004, 010). */
public interface GetBoardTrashQuery {

  /**
   * Corbeille du tableau.
   *
   * @param caller appelant
   * @param board tableau
   * @return listes et cartes à la corbeille
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   */
  BoardTrashView getBoardTrash(UserId caller, BoardId board);
}
