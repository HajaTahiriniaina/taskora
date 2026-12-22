package com.taskora.notification.application.port.out;

/**
 * Écritures de {@code taskora.notification} : {@code is_read} et suppression, jamais autre chose.
 */
public interface NotificationCommandPort {

  /**
   * {@code UPDATE notification SET is_read = 1 WHERE id = ? AND recipient_id = ?}.
   *
   * @param notificationId identifiant
   * @param userId destinataire
   * @return vrai si la ligne a été trouvée (supprimée entre-temps : faux)
   */
  boolean markRead(int notificationId, long userId);

  /**
   * {@code UPDATE notification SET is_read = 1 WHERE recipient_id = ?} (lues ou non).
   *
   * @param userId destinataire
   */
  void markAllRead(long userId);

  /**
   * {@code DELETE FROM notification WHERE id = ? AND recipient_id = ?}.
   *
   * @param notificationId identifiant
   * @param userId destinataire
   * @return vrai si une ligne a été supprimée
   */
  boolean delete(int notificationId, long userId);
}
