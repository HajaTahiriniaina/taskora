package com.taskora.board.application.service;

import com.taskora.board.application.port.in.DeleteCommentUseCase;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ForbiddenException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.CommentAccessView;
import java.time.Clock;
import java.util.Map;

/**
 * {@code deleteComment} (B-ADR-16 point 7, SC-COMMENT-024) : accès hors transaction, 403 E2, puis
 * verrou de la carte, suppression et, dans la même transaction, message {@code StorageKeysReleased}
 * pour les fichiers du commentaire qui ne servent plus nulle part. Ni activité, ni appel à un autre
 * service : le relais de l'outbox livre le message après validation.
 */
public class DeleteCommentService implements DeleteCommentUseCase {
  private final ChildAccessQueryPort access;
  private final CommentCommandPort comments;
  private final CommentFileKeysPort files;
  private final FileRelease release;
  private final UnitOfWorkPort unitOfWork;
  private final Clock clock;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param access accès au commentaire
   * @param comments écritures
   * @param files clés du commentaire et usages ailleurs
   * @param html analyse HTML5 du contenu stocké
   * @param outbox outbox transactionnelle
   * @param unitOfWork transaction
   * @param clock horloge UTC des événements
   */
  public DeleteCommentService(
      ChildAccessQueryPort access,
      CommentCommandPort comments,
      CommentFileKeysPort files,
      CommentHtmlPort html,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    this.access = access;
    this.comments = comments;
    this.files = files;
    this.release = new FileRelease(files, html, outbox);
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  @Override
  public void delete(UserId caller, CommentId comment) {
    CommentAccessView view = access.comment(comment, caller);
    Role role = policy.requireMemberOfChild(view.access());
    CardId card = view.card();
    BoardId board = view.access().boardId();
    if (card == null || board == null) {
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
      Map<String, String> candidates =
          release.candidates(files.attachments(comment), files.content(comment).stream().toList());
      if (!comments.deleteComment(comment)) {
        throw new ResourceNotFoundException();
      }
      release.release(board, candidates, clock.instant());
      return comment;
    });
  }
}
