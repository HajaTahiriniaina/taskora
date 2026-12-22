package com.taskora.notification.application.port.in;

import org.checkerframework.checker.nullness.qual.Nullable;

/** {@code POST /api/push/subscriptions} (N-ADR-12 point 1). */
public interface SubscribeUseCase {

  /**
   * Abonne un navigateur, ou le rattache au compte courant si son endpoint est déjà connu.
   *
   * @param userId compte courant
   * @param endpoint endpoint déjà contrôlé
   * @param p256dh clé déjà contrôlée
   * @param auth secret déjà contrôlé
   * @param device libellé, ou nul
   * @return identifiant de l'abonnement
   */
  int subscribe(long userId, String endpoint, String p256dh, String auth, @Nullable String device);
}
