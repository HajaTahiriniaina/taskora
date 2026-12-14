package com.taskora.board.application.port.in;

/** Passe de la purge planifiée (SC-TRASH-008, 012). */
public interface PurgeExpiredTrashUseCase {

  /**
   * Joue une passe : état effectif relu, verrous d'instance et nommé, purge des tableaux, puis des
   * listes, puis des cartes échus ; jamais d'exception pour un élément en échec (comptée).
   *
   * @return rapport (en nombres seulement)
   */
  TrashPurgePassReport runPass();
}
