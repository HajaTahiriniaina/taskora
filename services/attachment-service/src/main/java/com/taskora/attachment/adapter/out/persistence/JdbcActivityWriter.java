package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.ActivityWriterPort;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Historique : insertion seule dans {@code taskora.activity}, les 5 colonnes du §4.4. */
public class JdbcActivityWriter implements ActivityWriterPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcActivityWriter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(
      int cardId, long actorId, String type, String dataJson, LocalDateTime createdAt) {
    jdbc.sql(
            "INSERT INTO activity (card_id, actor_id, type, data, created_at)"
                + " VALUES (?, ?, ?, ?, ?)")
        .param(cardId)
        .param(actorId)
        .param(type)
        .param(dataJson)
        .param(createdAt)
        .update();
  }
}
