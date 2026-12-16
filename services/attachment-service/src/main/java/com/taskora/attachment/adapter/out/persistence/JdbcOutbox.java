package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.OutboxPort;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Événements {@code HELD} de {@code attachment.outbox_message} ; identifiants seulement. */
public class JdbcOutbox implements OutboxPort {
  private final JdbcClient jdbc;
  private final Clock clock;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   * @param clock horloge
   */
  public JdbcOutbox(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public void hold(String type, int aggregateId, int cardId, long actorId) {
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    String payload =
        "{\"attachmentId\":"
            + aggregateId
            + ",\"cardId\":"
            + cardId
            + ",\"actorId\":"
            + actorId
            + "}";
    jdbc.sql(
            "INSERT INTO attachment.outbox_message (event_id, type, destination, aggregate_id,"
                + " payload, occurred_at, available_at, status)"
                + " VALUES (?, ?, 'broker', ?, ?, ?, ?, 'HELD')")
        .param(UUID.randomUUID().toString())
        .param(type)
        .param(aggregateId)
        .param(payload)
        .param(now)
        .param(now)
        .update();
  }
}
