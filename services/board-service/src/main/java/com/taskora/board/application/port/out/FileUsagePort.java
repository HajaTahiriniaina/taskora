package com.taskora.board.application.port.out;

import java.util.Collection;
import java.util.Set;

/**
 * Usages d'un fichier du stockage dans toute la base (SC-COMMENT-024, SC-TRASH-020) : une seule
 * règle pour la suppression d'un commentaire et la purge de la corbeille.
 */
public interface FileUsagePort {

  /**
   * Fichiers encore cités quelque part, tous tableaux, corbeille et archives comprises : une pièce
   * jointe, ou un texte. À appeler dans la transaction, <b>après</b> la suppression s'il y en a
   * une.
   *
   * @param objectIds identifiants d'objet ({@code UploadKey#objectId})
   * @return ceux qui servent encore
   */
  Set<String> stillUsed(Collection<String> objectIds);
}
