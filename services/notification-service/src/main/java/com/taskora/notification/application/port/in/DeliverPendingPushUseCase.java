package com.taskora.notification.application.port.in;

/** T3 : un passage du relais de la file push (N-ADR-13 points 4 à 7). */
public interface DeliverPendingPushUseCase {
  /** Réserve et traite un lot de 50 lignes dues au plus ; nombre de lignes réservées. */
  int deliverDue();
}
