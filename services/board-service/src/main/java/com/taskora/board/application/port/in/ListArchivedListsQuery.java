package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.util.List;

/** Listes archivées d'un tableau (SC-ARCHIVE-005). */
public interface ListArchivedListsQuery {

  /**
   * Listes archivées hors corbeille, de la plus récemment archivée à la plus ancienne.
   *
   * @param caller appelant
   * @param board tableau
   * @return listes avec leur nombre de cartes
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   */
  List<ListView> listArchivedLists(UserId caller, BoardId board);
}
