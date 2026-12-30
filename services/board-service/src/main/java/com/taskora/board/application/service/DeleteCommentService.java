package com.taskora.board.application.service;

import com.taskora.board.application.port.in.DeleteCommentUseCase;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ForbiddenException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.CommentAccessView;

/**
 * {@code deleteComment} (B-ADR-16 point 7) : accès hors transaction, 403 E2, puis verrou de la
 * carte et suppression ; ni activité, ni outbox, ni appel à un autre service.
 */
public class DeleteCommentService implements DeleteCommentUseCase {
  private final ChildAccessQueryPort access;
  private final CommentCommandPort comments;
  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param access accès au commentaire
   * @param comments écritures
   * @param unitOfWork transaction
   */
  public DeleteCommentService(
      ChildAccessQueryPort access, CommentCommandPort comments, UnitOfWorkPort unitOfWork) {
    this.access = access;
    this.comments = comments;
    this.unitOfWork = unitOfWork;
  }

  @Override
  public void delete(UserId caller, CommentId comment) {
    CommentAccessView view = access.comment(comment, caller);
    Role role = policy.requireMemberOfChild(view.access());
    CardId card = view.card();
    if (card == null) {
      throw new ResourceNotFoundException();
    }
    UserId author = view.author();
    boolean own = author != null && author.equals(caller);
    if (!own && !role.canManage()) {
      throw new ForbiddenException(DomainMessages.COMMENT_DELETE_FORBIDDEN);
    }
    unitOfWork.inTransaction(() -> {
      // Carte disparue entre-temps : le commentaire l'est aussi (cascade), 0 ligne → 404.
      comments.lockCard(card);
      if (!comments.deleteComment(comment)) {
        throw new ResourceNotFoundException();
      }
      return comment;
    });
  }
}
