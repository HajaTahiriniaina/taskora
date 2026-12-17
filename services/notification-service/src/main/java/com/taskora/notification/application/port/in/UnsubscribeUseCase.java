package com.taskora.notification.application.port.in;

/** {@code DELETE /api/push/subscriptions} (N-ADR-12 point 1). */
public interface UnsubscribeUseCase {

  /**
   * Supprime l'abonnement de l'endpoint s'il appartient au compte.
   *
   * @param userId compte courant
   * @param endpoint endpoint
   */
  void unsubscribe(long userId, String endpoint);
}
