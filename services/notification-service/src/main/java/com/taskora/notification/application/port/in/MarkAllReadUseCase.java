package com.taskora.notification.application.port.in;

/** {@code POST /api/notifications/read-all}. */
public interface MarkAllReadUseCase {

  /**
   * Marque toutes les notifications du compte comme lues (lues ou non).
   *
   * @param userId compte courant
   */
  void markAllRead(long userId);
}
