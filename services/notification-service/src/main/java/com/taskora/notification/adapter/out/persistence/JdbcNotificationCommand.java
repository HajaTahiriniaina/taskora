package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.NotificationCommandPort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Squelette de T1 (BackTesteur) : écritures de N-ADR-2 point 2, à écrire par BackCodeur. */
public final class JdbcNotificationCommand implements NotificationCommandPort {

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcNotificationCommand(JdbcClient jdbc) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public boolean markRead(int notificationId, long userId) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void markAllRead(long userId) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public boolean delete(int notificationId, long userId) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
