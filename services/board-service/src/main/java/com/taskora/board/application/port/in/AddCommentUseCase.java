package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;

/** {@code POST /api/cards/{id}/comments} (T4, B-ADR-16). */
public interface AddCommentUseCase {

  /**
   * Commente une carte ; les fichiers {@code /uploads/} du contenu deviennent des pièces jointes.
   *
   * @param caller appelant
   * @param card carte
   * @param body corps brut (vide = {@code {}})
   * @return commentaire et pièces jointes créés
   */
  CommentCreatedView add(UserId caller, CardId card, byte[] body);
}
