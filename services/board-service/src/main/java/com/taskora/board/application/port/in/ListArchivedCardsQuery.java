package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.util.function.Supplier;

/** Cartes archivées d'un tableau, avec recherche (SC-ARCHIVE-006). */
public interface ListArchivedCardsQuery {
  /** Taille fixe d'une page d'archives. */
  int PAGE_SIZE = 30;

  /**
   * Page d'archives, après la politique d'accès au tableau.
   *
   * @param caller appelant
   * @param board tableau
   * @param request analyse des paramètres, appelée <b>après</b> la politique d'accès
   * @return page
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException {@code Paramètre invalide.}
   */
  ArchivedCardPageView listArchivedCards(
      UserId caller, BoardId board, Supplier<ArchivedCardsRequest> request);
}
