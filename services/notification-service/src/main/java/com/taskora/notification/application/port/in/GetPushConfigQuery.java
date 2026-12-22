package com.taskora.notification.application.port.in;

/** {@code GET /api/push} (N-ADR-12 point 1) : une seule requête sur les appareils. */
public interface GetPushConfigQuery {

  /**
   * Configuration Web Push et appareils du compte.
   *
   * @param userId compte courant
   * @return configuration et appareils
   */
  PushConfigView getPushConfig(long userId);
}
