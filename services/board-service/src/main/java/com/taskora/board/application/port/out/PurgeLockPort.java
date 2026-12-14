package com.taskora.board.application.port.out;

/**
 * Verrous de la purge planifiée : verrou d'instance ({@code board.scheduler_lock}, nom {@code
 * trash-purge}) puis verrou nommé commun avec Symfony (connexion dédiée tenue toute la passe).
 */
public interface PurgeLockPort {

  /**
   * Prend le verrou d'instance (une seule instance de board-service exécute la passe).
   *
   * @return faux si une autre instance le détient
   */
  boolean tryAcquireInstance();

  /**
   * Prend le verrou nommé commun, sans attente.
   *
   * @return faux si l'autre côté (ou une autre instance) le détient
   */
  boolean tryAcquireGlobal();

  /**
   * Le verrou nommé est-il toujours détenu par cette passe ? Prolonge aussi le verrou d'instance.
   *
   * @return faux si un verrou a été perdu
   */
  boolean stillHeld();

  /** Libère les deux verrous (idempotent). */
  void release();
}
