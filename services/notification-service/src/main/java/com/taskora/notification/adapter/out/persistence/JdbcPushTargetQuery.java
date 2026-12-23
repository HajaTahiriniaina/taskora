package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.PushTargetQueryPort;
import com.taskora.notification.domain.push.PushTarget;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Appareils visés par la file, lus dans {@code taskora.push_subscription}. */
public final class JdbcPushTargetQuery implements PushTargetQueryPort {
  private static final String SELECT = "SELECT id, endpoint, p256dh, auth FROM push_subscription";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcPushTargetQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<PushTarget> targetsOf(long userId) {
    return jdbc.sql(SELECT + " WHERE user_id = ? ORDER BY id")
        .param(userId)
        .query((rs, n) -> target(rs))
        .list();
  }

  @Override
  public Optional<PushTarget> target(long subscriptionId, long userId) {
    return jdbc.sql(SELECT + " WHERE id = ? AND user_id = ?")
        .param(subscriptionId)
        .param(userId)
        .query((rs, n) -> target(rs))
        .optional();
  }

  private static PushTarget target(ResultSet rs) throws SQLException {
    return new PushTarget(
        rs.getLong("id"), text(rs, "endpoint"), text(rs, "p256dh"), text(rs, "auth"));
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    String value = rs.getString(column);
    if (value == null) {
      throw new SQLException(column + " NULL");
    }
    return value;
  }
}
