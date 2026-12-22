package com.taskora.notification.application.port.in;

/** {@code DELETE /api/notifications/{id}} : mêmes règles que le marquage (EN1 à EN4). */
public interface DeleteNotificationUseCase {

  /**
   * Supprime une notification du compte.
   *
   * @param userId compte courant
   * @param notificationId identifiant (forme canonique déjà contrôlée)
   * @throws com.taskora.notification.domain.exception.ResourceNotFoundException inexistante ou d'un
   *     autre compte
   */
  void delete(long userId, int notificationId);
}
