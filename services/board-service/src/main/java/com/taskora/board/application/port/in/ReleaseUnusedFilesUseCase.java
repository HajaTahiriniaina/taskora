package com.taskora.board.application.port.in;

import java.util.List;
import java.util.OptionalInt;

/** Fichiers du stockage qui ne servent plus nulle part (SC-TRASH-024, SC-TRASH-025). */
public interface ReleaseUnusedFilesUseCase {

  /**
   * Compte, sans rien écrire.
   *
   * @param keys clés du stockage, distinctes et conformes au motif
   * @return nombres
   */
  UnusedFilesReport count(List<String> keys);

  /**
   * Cherche de nouveau les usages, puis envoie les fichiers inutilisés à la suppression.
   *
   * @param keys clés du stockage, distinctes et conformes au motif
   * @param confirmed nombre exact de fichiers à supprimer, exigé si {@link
   *     UnusedFilesReport#confirmationRequired()}
   * @return nombres et suite donnée
   */
  UnusedFilesReport release(List<String> keys, OptionalInt confirmed);
}
