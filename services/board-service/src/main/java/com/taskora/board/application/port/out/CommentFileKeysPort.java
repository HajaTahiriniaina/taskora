package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.CommentId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Lectures nécessaires à la libération des fichiers d'un commentaire supprimé (SC-COMMENT-024),
 * exécutées <b>dans</b> la transaction de la suppression.
 */
public interface CommentFileKeysPort {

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

  /**
   * Fichiers encore cités quelque part, tous tableaux, corbeille et archives comprises : une pièce
   * jointe, ou un texte. À appeler <b>après</b> la suppression du commentaire.
   *
   * @param objectIds identifiants d'objet ({@code UploadKey#objectId})
   * @return ceux qui servent encore
   */
  Set<String> stillUsed(Collection<String> objectIds);
}
