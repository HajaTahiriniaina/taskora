package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.StorageReleaseReceiptPort;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reçus de {@code release} dans {@code attachment.internal_event_receipt} (T4). */
public class JdbcStorageReleaseReceipt implements StorageReleaseReceiptPort {
  private static final String TYPE = "StorageKeysReleased";

  private final JdbcClient jdbc;
  private final Clock clock;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès SQL
   * @param clock horloge de {@code received_at}
   */
  public JdbcStorageReleaseReceipt(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public boolean isRecorded(String eventId) {
    return jdbc.sql("SELECT COUNT(*) FROM attachment.internal_event_receipt WHERE event_id = ?")
            .param(eventId)
            .query(Long.class)
            .single()
        > 0;
  }

  @Override
  public boolean insertIfAbsent(String eventId) {
    try {
      jdbc.sql(
              "INSERT INTO attachment.internal_event_receipt (event_id, type, received_at)"
                  + " VALUES (?, ?, ?)")
          .param(eventId)
          .param(TYPE)
          .param(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
          .update();
      return true;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }
}
