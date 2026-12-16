package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.NotificationQueryPort;
import com.taskora.notification.domain.model.NotificationRow;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Squelette de T1 (BackTesteur) : requêtes exactes de N-ADR-2 point 2, à écrire par BackCodeur. */
public final class JdbcNotificationQuery implements NotificationQueryPort {

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcNotificationQuery(JdbcClient jdbc) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public List<NotificationRow> latest(long userId, int limit) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public long countUnread(long userId) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Optional<NotificationRow> findOwn(int notificationId, long userId) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
