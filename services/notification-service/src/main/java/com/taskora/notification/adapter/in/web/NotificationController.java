package com.taskora.notification.adapter.in.web;

import com.taskora.notification.application.port.in.CountUnreadQuery;
import com.taskora.notification.application.port.in.DeleteNotificationUseCase;
import com.taskora.notification.application.port.in.ListNotificationsQuery;
import com.taskora.notification.application.port.in.MarkAllReadUseCase;
import com.taskora.notification.application.port.in.MarkReadUseCase;

/**
 * Squelette de T1 (BackTesteur) : les cinq routes {@code ^/api/notifications(/.*)?$}, qui ne
 * dépendent que des cas d'utilisation. Les annotations Spring sont à poser par BackCodeur.
 */
public class NotificationController {

  /**
   * Crée le contrôleur.
   *
   * @param list liste
   * @param count compteur
   * @param markRead marquage d'une notification
   * @param markAllRead marquage de toutes
   * @param delete suppression
   */
  public NotificationController(
      ListNotificationsQuery list,
      CountUnreadQuery count,
      MarkReadUseCase markRead,
      MarkAllReadUseCase markAllRead,
      DeleteNotificationUseCase delete) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
