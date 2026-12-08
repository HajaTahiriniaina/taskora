package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.CommentCreatedView;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentFiles;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;
import java.time.LocalDateTime;

/** Écritures JDBC des commentaires, dans la transaction du cas d'utilisation. */
public interface CommentCommandPort {

  /**
   * {@code SELECT id FROM card WHERE id = ? FOR UPDATE}.
   *
   * @param card carte
   * @return faux si la carte n'existe plus
   */
  boolean lockCard(CardId card);

  /**
   * Insère un commentaire ({@code external_author} NULL).
   *
   * @param card carte
   * @param author auteur
   * @param content contenu stocké
   * @param createdAt heure murale de Paris (R4)
   * @return commentaire créé
   */
  CommentId insertComment(CardId card, UserId author, String content, LocalDateTime createdAt);

  /**
   * Insère une pièce jointe de commentaire ({@code thumb_key}, {@code preview_key} NULL).
   *
   * @param card carte
   * @param uploader auteur du commentaire
   * @param comment commentaire
   * @param file fichier
   * @param createdAt même date que le commentaire (R4)
   * @return identifiant de la pièce jointe
   * @throws AttachmentWriteDeniedException droit {@code INSERT} absent (1142)
   */
  int insertAttachment(
      CardId card,
      UserId uploader,
      CommentId comment,
      CommentFiles.NewFile file,
      LocalDateTime createdAt);

  /**
   * Relit, dans la transaction, le commentaire créé et ses pièces jointes (ordre de création) pour
   * la réponse 201 ({@code Presenter::comment} et {@code Presenter::attachment}).
   *
   * @param comment commentaire
   * @return commentaire et pièces jointes
   */
  CommentCreatedView created(CommentId comment);

  /**
   * {@code DELETE FROM comment WHERE id = ?} (cascades InnoDB).
   *
   * @param comment commentaire
   * @return faux si aucune ligne n'a été supprimée
   */
  boolean deleteComment(CommentId comment);
}
