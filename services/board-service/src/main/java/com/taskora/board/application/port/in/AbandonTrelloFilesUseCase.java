package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.TrelloLink;
import java.util.List;

/** Ajoute en liens, à la description de leur carte, les fichiers laissés sur Trello (IF20). */
public interface AbandonTrelloFilesUseCase {

  /**
   * Une transaction : tout ou rien.
   *
   * @param board tableau de l'import
   * @param links fichiers, dans l'ordre reçu
   * @throws com.taskora.board.domain.exception.ValidationException carte d'un autre tableau, ou
   *     description résultante trop grande
   */
  void abandon(BoardId board, List<TrelloLink> links);
}
