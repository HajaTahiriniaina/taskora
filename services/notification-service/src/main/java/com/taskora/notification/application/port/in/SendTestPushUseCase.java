package com.taskora.notification.application.port.in;

/** {@code POST /api/push/test} (N-ADR-12 points 1 et 6). */
public interface SendTestPushUseCase {

  /**
   * Envoie la bannière de test à l'abonnement de l'endpoint appartenant au compte.
   *
   * @param userId compte courant
   * @param endpoint endpoint, vide s'il est absent ou n'est pas une chaîne
   * @return issue de l'envoi
   */
  TestPushOutcome sendTest(long userId, String endpoint);
}
