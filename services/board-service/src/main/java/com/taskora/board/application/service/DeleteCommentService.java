package com.taskora.board.application.service;

import com.taskora.board.application.port.in.DeleteCommentUseCase;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;

/**
 * {@code deleteComment} (B-ADR-16 point 7) : accès hors transaction, 403 E2, puis verrou de la
 * carte et suppression ; ni activité, ni outbox, ni appel à Symfony.
 */
public class DeleteCommentService implements DeleteCommentUseCase {

  /**
   * Assemble le cas d'utilisation.
   *
   * @param access accès au commentaire
   * @param comments écritures
   * @param unitOfWork transaction
   */
  @SuppressWarnings("unused")
  public DeleteCommentService(
      ChildAccessQueryPort access, CommentCommandPort comments, UnitOfWorkPort unitOfWork) {
    // Squelette (BackTesteur) : implémentation par BackCodeur.
  }

  @Override
  public void delete(UserId caller, CommentId comment) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
