package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.CommentId;
import java.util.List;
import java.util.Optional;

/**
 * Lectures nécessaires à la libération des fichiers d'un commentaire supprimé (SC-COMMENT-024),
 * exécutées <b>dans</b> la transaction de la suppression.
 */
public interface CommentFileKeysPort extends FileUsagePort {

  /**
   * Contenu stocké du commentaire.
   *
   * @param comment commentaire
   * @return contenu, ou vide si le commentaire n'existe plus
   */
  Optional<String> content(CommentId comment);

  /**
   * Clés des pièces jointes du commentaire, par id croissant.
   *
   * @param comment commentaire
   * @return lignes
   */
  List<AttachmentFileKeys> attachments(CommentId comment);
}
