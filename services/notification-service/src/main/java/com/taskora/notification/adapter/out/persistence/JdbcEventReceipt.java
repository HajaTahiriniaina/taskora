package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.EventReceiptPort;
import java.time.LocalDateTime;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reçu partagé avec Symfony (D-NOTIF-3 = a). La clé primaire sérialise les livraisons concurrentes
 * d'un même {@code eventId} : la seconde attend la première, puis reçoit 1062.
 */
public final class JdbcEventReceipt implements EventReceiptPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcEventReceipt(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean record(String eventId, String type, LocalDateTime receivedAt) {
    try {
      jdbc.sql("INSERT INTO internal_event_receipt (event_id, type, received_at) VALUES (?, ?, ?)")
          .param(eventId)
          .param(type)
          .param(receivedAt)
          .update();
      return true;
    } catch (DataAccessException e) {
      if (SqlErrors.has(e, SqlErrors.DUPLICATE_KEY)) {
        return false;
      }
      throw e;
    }
  }
}
