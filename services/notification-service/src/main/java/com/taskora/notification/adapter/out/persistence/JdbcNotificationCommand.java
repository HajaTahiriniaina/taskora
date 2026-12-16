package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.NotificationCommandPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Écritures de N-ADR-2 point 2 : {@code is_read} et suppression, jamais autre chose (le compte
 * {@code notification} n'a que {@code UPDATE (is_read)}). Le nombre de lignes <b>trouvées</b> fait
 * foi ({@code useAffectedRows=false}, défaut du pilote) : remarquer une notification déjà lue rend
 * 1.
 */
public final class JdbcNotificationCommand implements NotificationCommandPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcNotificationCommand(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean markRead(int notificationId, long userId) {
    return jdbc.sql("UPDATE notification SET is_read = 1 WHERE id = ? AND recipient_id = ?")
            .param(notificationId)
            .param(userId)
            .update()
        > 0;
  }

  @Override
  public void markAllRead(long userId) {
    jdbc.sql("UPDATE notification SET is_read = 1 WHERE recipient_id = ?").param(userId).update();
  }

  @Override
  public boolean delete(int notificationId, long userId) {
    return jdbc.sql("DELETE FROM notification WHERE id = ? AND recipient_id = ?")
            .param(notificationId)
            .param(userId)
            .update()
        > 0;
  }
}
