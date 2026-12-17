package com.taskora.notification.application.port.in;

/** {@code GET /api/notifications} : compteur et 40 plus récentes (N-ADR-2, 2 requêtes). */
public interface ListNotificationsQuery {

  /**
   * Liste les notifications du compte.
   *
   * @param userId compte courant
   * @return compteur et éléments
   */
  NotificationList list(long userId);
}
