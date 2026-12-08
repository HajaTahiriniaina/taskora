package com.taskora.board.application.service;

import com.taskora.board.application.port.in.AddCommentUseCase;
import com.taskora.board.application.port.in.CommentCreatedView;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.AttachmentKeysPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentClockPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.CommentContextPort;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.RichTextSanitizerPort;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;

/**
 * {@code addComment} (B-ADR-16 point 3) : accès, corps, valeurs dérivées, clés connues, inspection
 * <b>hors</b> transaction, contexte, puis transaction unique (commentaire, pièces jointes,
 * activités, outbox).
 */
public class AddCommentService implements AddCommentUseCase {

  /**
   * Assemble le cas d'utilisation (Java pur, {@code config.T4Config}).
   *
   * @param access accès à la carte
   * @param parser analyse du corps (U13)
   * @param sanitizer nettoyeur HTML (B-ADR-7)
   * @param html analyse HTML5 du contenu stocké
   * @param keys clés déjà connues
   * @param storage inspection du stockage
   * @param context contexte de notification
   * @param comments écritures
   * @param activities historique
   * @param outbox outbox
   * @param unitOfWork transaction
   * @param wallClock heure murale de Paris
   * @param clock horloge UTC des événements
   */
  @SuppressWarnings("unused")
  public AddCommentService(
      ChildAccessQueryPort access,
      RequestBodyParser parser,
      RichTextSanitizerPort sanitizer,
      CommentHtmlPort html,
      AttachmentKeysPort keys,
      StorageInspectionPort storage,
      CommentContextPort context,
      CommentCommandPort comments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      CommentClockPort wallClock,
      Clock clock) {
    // Squelette (BackTesteur) : implémentation par BackCodeur.
  }

  @Override
  public CommentCreatedView add(UserId caller, CardId card, byte[] body) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
