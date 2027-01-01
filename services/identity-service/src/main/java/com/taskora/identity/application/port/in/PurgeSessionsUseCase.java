package com.taskora.identity.application.port.in;

/** Purge des sessions mobiles finies. */
public interface PurgeSessionsUseCase {
  /**
   * Efface un lot de sessions finies depuis plus de 30 jours.
   *
   * @param limit taille du lot
   * @return nombre de sessions effacées
   */
  int purge(int limit);
}
