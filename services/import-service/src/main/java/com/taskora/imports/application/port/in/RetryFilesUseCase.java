package com.taskora.imports.application.port.in;

/** Remise en attente des fichiers en échec. */
public interface RetryFilesUseCase {
  /**
   * Remet en attente les 100 premiers échecs.
   *
   * @param boardId tableau
   */
  void retry(long boardId);
}
