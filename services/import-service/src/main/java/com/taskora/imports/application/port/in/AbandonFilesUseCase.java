package com.taskora.imports.application.port.in;

/** « Laisser sur Trello » : les fichiers non copiés deviennent des liens sur leur carte. */
public interface AbandonFilesUseCase {
  /**
   * Traite les fichiers libres, page par page, jusqu'à l'échéance.
   *
   * @param boardId tableau
   */
  void abandon(long boardId);
}
