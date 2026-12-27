package com.taskora.imports.application.port.in;

/** Accès aux fichiers Trello d'un tableau, lu une fois par requête, avant le corps. */
public interface AuthorizeTrelloFilesUseCase {
  /**
   * Exige un propriétaire ou un administrateur du tableau.
   *
   * @param boardId tableau
   * @param userId appelant
   */
  void authorize(long boardId, long userId);
}
