package com.taskora.notification.application.port.in;

/** {@code GET /api/notifications/unread-count} : une seule requête SQL (SC-NOTIF-023). */
public interface CountUnreadQuery {

  /**
   * Compte les non lues du compte.
   *
   * @param userId compte courant
   * @return nombre de non lues
   */
  long countUnread(long userId);
}
