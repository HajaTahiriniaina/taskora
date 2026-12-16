package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.NotificationQueryPort;
import com.taskora.notification.domain.model.NotificationRow;
import com.taskora.notification.domain.model.UserSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Requêtes exactes de N-ADR-2 point 2 : une seule requête pour la liste (tableau et acteur joints,
 * aucun N+1), une pour le compteur. Paramètres liés seulement, ordre {@code created_at DESC, id
 * DESC}, aucune lecture de la corbeille ni de {@code board_member}, aucun cache. {@code
 * notification} non qualifié désigne {@code taskora.notification} (base par défaut de la
 * connexion).
 */
public final class JdbcNotificationQuery implements NotificationQueryPort {
  private static final String SELECT =
      "SELECT n.id, n.type, n.message, n.is_read, n.board_id, n.card_id, n.created_at,"
          + " b.title AS board_title, a.id AS actor_id, a.name AS actor_name,"
          + " a.email AS actor_email, a.avatar_color AS actor_avatar_color"
          + " FROM notification n"
          + " LEFT JOIN board b ON b.id = n.board_id"
          + " LEFT JOIN `user` a ON a.id = n.actor_id";
  private static final String LATEST =
      SELECT + " WHERE n.recipient_id = ? ORDER BY n.created_at DESC, n.id DESC LIMIT ?";
  private static final String OWN = SELECT + " WHERE n.id = ? AND n.recipient_id = ?";
  private static final String UNREAD =
      "SELECT COUNT(*) FROM notification WHERE recipient_id = ? AND is_read = 0";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcNotificationQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<NotificationRow> latest(long userId, int limit) {
    return jdbc.sql(LATEST).param(userId).param(limit).query((rs, n) -> row(rs)).list();
  }

  @Override
  public long countUnread(long userId) {
    return Objects.requireNonNull(jdbc.sql(UNREAD).param(userId).query(Long.class).single());
  }

  @Override
  public Optional<NotificationRow> findOwn(int notificationId, long userId) {
    return jdbc.sql(OWN).param(notificationId).param(userId).query((rs, n) -> row(rs)).optional();
  }

  private static NotificationRow row(ResultSet rs) throws SQLException {
    int actorId = rs.getInt("actor_id");
    UserSummary actor =
        rs.wasNull()
            ? null
            : new UserSummary(
                actorId,
                text(rs, "actor_name"),
                text(rs, "actor_email"),
                text(rs, "actor_avatar_color"));
    return new NotificationRow(
        rs.getInt("id"),
        text(rs, "type"),
        text(rs, "message"),
        rs.getBoolean("is_read"),
        actor,
        integer(rs, "board_id"),
        rs.getString("board_title"),
        integer(rs, "card_id"),
        createdAt(rs));
  }

  private static LocalDateTime createdAt(ResultSet rs) throws SQLException {
    LocalDateTime value = rs.getObject("created_at", LocalDateTime.class);
    if (value == null) {
      throw new SQLException("created_at NULL");
    }
    return value;
  }

  private static @Nullable Integer integer(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    String value = rs.getString(column);
    return value == null ? "" : value;
  }
}
