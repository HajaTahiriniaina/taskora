package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;

/** Lecture du contexte de notification d'un commentaire (nombre constant de requêtes). */
public interface CommentContextPort {

  /**
   * Charge le contexte.
   *
   * @param card carte
   * @param author auteur
   * @return contexte
   */
  CommentContext load(CardId card, UserId author);
}
