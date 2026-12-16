package com.taskora.notification.application.port.in;

/** {@code GET /api/push} (N-ADR-12 point 1). Squelette de T2 : signature laissée à BackCodeur. */
public interface GetPushConfigQuery {

  /**
   * Configuration Web Push et appareils du compte.
   *
   * @param userId compte courant
   * @return vue de la configuration (type à préciser par BackCodeur)
   */
  Object getPushConfig(long userId);
}
