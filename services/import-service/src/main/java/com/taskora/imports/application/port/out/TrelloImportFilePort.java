package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.file.FileCounts;
import com.taskora.imports.domain.file.FileFailure;
import java.util.List;

/** File des fichiers Trello : chaque lecture et écriture porte sur un tableau ou une prise. */
public interface TrelloImportFilePort {
  /**
   * Compteurs d'un tableau.
   *
   * @param boardId tableau
   * @return compteurs
   */
  FileCounts counts(long boardId);

  /**
   * Premiers échecs par identifiant.
   *
   * @param boardId tableau
   * @param limit nombre maximal
   * @return échecs
   */
  List<FileFailure> failures(long boardId, int limit);

  /**
   * Remet en attente les premiers échecs, erreur effacée.
   *
   * @param boardId tableau
   * @param limit nombre maximal
   */
  void retry(long boardId, int limit);

  /**
   * Retire de la file les lignes non copiées que la passe tient encore.
   *
   * @param boardId tableau
   * @param fileIds fichiers, au moins un
   * @param owner passe
   */
  void deleteAbandoned(long boardId, List<Long> fileIds, String owner);

  /**
   * Passe une ligne en attente à {@code done} ; sans identifiant si la pièce jointe a disparu.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param attachmentId pièce jointe
   * @return faux si la ligne n'était plus en attente
   */
  boolean markDone(long boardId, long fileId, long attachmentId);

  /**
   * Met une ligne en attente en échec.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param error motif
   * @return faux si la ligne n'était plus en attente
   */
  boolean markFailed(long boardId, long fileId, String error);

  /**
   * Note un délai sur une ligne qui reste en attente.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param error compteur
   */
  void markDelayed(long boardId, long fileId, String error);
}
