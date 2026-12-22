package com.taskora.notification.application.port.in;

import com.taskora.notification.domain.model.NotificationView;

/** {@code POST /api/notifications/{id}/read} : idempotent, EN1 à EN4 corrigés. */
public interface MarkReadUseCase {

  /**
   * Marque une notification du compte comme lue.
   *
   * @param userId compte courant
   * @param notificationId identifiant (forme canonique déjà contrôlée)
   * @return notification avec {@code read = true}
   * @throws com.taskora.notification.domain.exception.ResourceNotFoundException inexistante, d'un
   *     autre compte ou supprimée entre-temps
   */
  NotificationView markRead(long userId, int notificationId);
}
