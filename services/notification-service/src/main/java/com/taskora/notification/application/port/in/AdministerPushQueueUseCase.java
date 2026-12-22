package com.taskora.notification.application.port.in;

/** T3 : état et abandon de la file push, pour {@code --notification.push-drain}. */
public interface AdministerPushQueueUseCase {
  /**
   * Nombre de lignes {@code PENDING}, dues ou non.
   *
   * @return nombre
   */
  long countPending();

  /**
   * Passe toutes les lignes {@code PENDING} à {@code FAILED} ({@code abandoned}), sans envoi.
   *
   * @return nombre de lignes abandonnées
   */
  int abandonPending();
}
