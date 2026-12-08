package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;

/** {@code DELETE /api/comments/{id}} (T4, E2 corrigé). */
public interface DeleteCommentUseCase {

  /**
   * Supprime un commentaire (auteur, owner ou admin) ; cascades InnoDB des pièces jointes.
   *
   * @param caller appelant
   * @param comment commentaire
   */
  void delete(UserId caller, CommentId comment);
}
