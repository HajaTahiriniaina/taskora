package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.file.LeftFile;
import com.taskora.imports.domain.file.QueuePosition;
import com.taskora.imports.domain.file.QueuedFile;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Prise unique d'un fichier, aux heures de la base. */
public interface FileClaimPort {
  /** Supprime les prises expirées. */
  void deleteExpired();

  /**
   * Prochain fichier en attente que personne ne tient.
   *
   * @param boardId tableau
   * @param afterId identifiant déjà dépassé par la passe
   * @return identifiant
   */
  OptionalLong nextFree(long boardId, long afterId);

  /**
   * Prend un fichier pour 120 s, puis relit le propriétaire et le statut.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param owner passe
   * @return la ligne, vide si un autre la tient ou si elle n'est plus en attente
   */
  Optional<QueuedFile> claim(long boardId, long fileId, String owner);

  /**
   * Prochains fichiers non copiés que personne ne tient, par carte puis identifiant.
   *
   * @param boardId tableau
   * @param after position déjà dépassée
   * @param limit nombre maximal
   * @return positions, dans l'ordre
   */
  List<QueuePosition> nextFreePage(long boardId, QueuePosition after, int limit);

  /**
   * Prend une page pour 120 s, puis relit les fichiers tenus et non copiés.
   *
   * @param boardId tableau
   * @param fileIds fichiers, au moins un
   * @param owner passe
   * @return lignes tenues, par carte puis identifiant
   */
  List<LeftFile> claimAll(long boardId, List<Long> fileIds, String owner);

  /**
   * Rend les prises d'une page encore tenues.
   *
   * @param fileIds fichiers, au moins un
   * @param owner passe
   */
  void releaseAll(List<Long> fileIds, String owner);

  /**
   * Rend la prise.
   *
   * @param fileId fichier
   * @param owner passe
   * @return faux si la prise n'appartenait plus à la passe
   */
  boolean release(long fileId, String owner);
}
