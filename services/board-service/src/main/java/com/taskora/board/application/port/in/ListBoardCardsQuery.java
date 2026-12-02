package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.util.Map;
import java.util.function.Supplier;

/** Première page de plusieurs listes en une requête (SC-LIST-006). */
public interface ListBoardCardsQuery {

  /**
   * Pages groupées, après la politique d'accès au tableau.
   *
   * @param caller appelant
   * @param board tableau
   * @param request analyse des paramètres, appelée <b>après</b> la politique d'accès
   * @return page par identifiant de liste ouverte du tableau (20 au plus), dans l'ordre demandé
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException {@code Paramètre invalide.}
   */
  Map<Integer, CardPageView> listBoardCards(
      UserId caller, BoardId board, Supplier<BoardCardsRequest> request);
}
