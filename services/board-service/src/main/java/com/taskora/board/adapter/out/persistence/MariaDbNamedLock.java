package com.taskora.board.adapter.out.persistence;

/**
 * Verrou nommé MariaDB commun aux deux implémentations de la purge, sur une connexion dédiée hors
 * du pool transactionnel (squelette). Seule classe qui nomme la fonction de verrou de MariaDB
 * (T5ArchitectureTest).
 */
public class MariaDbNamedLock {

  /**
   * Tente de prendre le verrou, sans attente.
   *
   * @return vrai si pris
   */
  public boolean tryAcquire() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /** Libère le verrou et ferme la connexion dédiée. */
  public void release() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
