package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.NotificationCreationPort;
import com.taskora.notification.domain.model.NotificationType;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Une seule instruction {@code INSERT}, quel que soit le nombre de destinataires. */
public final class JdbcNotificationCreation implements NotificationCreationPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcNotificationCreation(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insertAll(
      NotificationType type,
      String message,
      @Nullable Long actorId,
      List<Long> recipientIds,
      @Nullable Long boardId,
      @Nullable Long cardId,
      LocalDateTime createdAt) {
    List<@Nullable Object> params = new ArrayList<>(recipientIds.size() * 7);
    for (Long recipientId : recipientIds) {
      params.add(type.value());
      params.add(message);
      params.add(createdAt);
      params.add(recipientId);
      params.add(actorId);
      params.add(boardId);
      params.add(cardId);
    }
    String rows = String.join(",", Collections.nCopies(recipientIds.size(), "(?,?,0,?,?,?,?,?)"));
    jdbc.sql(
            "INSERT INTO notification (type, message, is_read, created_at, recipient_id, actor_id,"
                + " board_id, card_id) VALUES "
                + rows)
        .params(params)
        .update();
  }
}
