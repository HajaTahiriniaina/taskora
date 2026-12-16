package com.taskora.notification.application.port.in;

/** {@code POST /api/push/test} (N-ADR-12 points 1 et 6). Squelette de T2. */
public interface SendTestPushUseCase {

  /**
   * Envoie la bannière de test à l'abonnement de l'endpoint appartenant au compte.
   *
   * @param userId compte courant
   * @param endpoint endpoint
   * @return issue de l'envoi (type à préciser par BackCodeur : envoyé, non abonné, refusé)
   */
  Object sendTest(long userId, String endpoint);
}
