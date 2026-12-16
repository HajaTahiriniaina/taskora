package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.domain.model.DeviceRow;
import com.taskora.notification.domain.push.PushTarget;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Adaptateur JDBC des abonnements Web Push : exactement les requêtes de N-ADR-2 point 2, paramètres
 * liés, jamais {@code ON DUPLICATE KEY UPDATE}. Le nombre de lignes <b>trouvées</b> fait foi
 * ({@code useAffectedRows=false}, défaut du pilote).
 */
public final class JdbcPushSubscriptions implements PushSubscriptionPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcPushSubscriptions(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<PushTarget> findTarget(String endpointHash, long userId) {
    return jdbc.sql(
            "SELECT id, endpoint, p256dh, auth FROM push_subscription"
                + " WHERE endpoint_hash = ? AND user_id = ?")
        .param(endpointHash)
        .param(userId)
        .query((rs, n) ->
            new PushTarget(
                rs.getLong("id"), text(rs, "endpoint"), text(rs, "p256dh"), text(rs, "auth")))
        .optional();
  }

  @Override
  public List<DeviceRow> devices(long userId) {
    return jdbc.sql(
            "SELECT id, kind, device, endpoint, created_at, last_success_at"
                + " FROM push_subscription WHERE user_id = ? ORDER BY created_at DESC, id DESC")
        .param(userId)
        .query((rs, n) -> device(rs))
        .list();
  }

  private static DeviceRow device(ResultSet rs) throws SQLException {
    return new DeviceRow(
        rs.getLong("id"),
        text(rs, "kind"),
        rs.getString("device"),
        text(rs, "endpoint"),
        createdAt(rs),
        rs.getObject("last_success_at", LocalDateTime.class));
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    String value = rs.getString(column);
    if (value == null) {
      throw new SQLException(column + " NULL");
    }
    return value;
  }

  private static LocalDateTime createdAt(ResultSet rs) throws SQLException {
    LocalDateTime value = rs.getObject("created_at", LocalDateTime.class);
    if (value == null) {
      throw new SQLException("created_at NULL");
    }
    return value;
  }

  @Override
  public boolean reattach(
      String endpointHash, long userId, String p256dh, String auth, @Nullable String device) {
    return jdbc.sql(
                "UPDATE push_subscription SET user_id = ?, p256dh = ?, auth = ?, device = ?"
                    + " WHERE endpoint_hash = ?")
            .param(userId)
            .param(p256dh)
            .param(auth)
            .param(device)
            .param(endpointHash)
            .update()
        > 0;
  }

  @Override
  public boolean insert(
      long userId,
      String endpoint,
      String endpointHash,
      String p256dh,
      String auth,
      @Nullable String device,
      LocalDateTime now) {
    try {
      jdbc.sql(
              "INSERT INTO push_subscription (user_id, kind, endpoint, endpoint_hash, p256dh,"
                  + " auth, device, created_at, last_success_at)"
                  + " VALUES (?, 'web', ?, ?, ?, ?, ?, ?, NULL)")
          .param(userId)
          .param(endpoint)
          .param(endpointHash)
          .param(p256dh)
          .param(auth)
          .param(device)
          .param(now)
          .update();
      return true;
    } catch (DataAccessException e) {
      if (SqlErrors.has(e, SqlErrors.DUPLICATE_KEY)) {
        return false;
      }
      throw e;
    }
  }

  @Override
  public int idOf(String endpointHash) {
    return jdbc.sql("SELECT id FROM push_subscription WHERE endpoint_hash = ?")
        .param(endpointHash)
        .query(Integer.class)
        .optional()
        .orElseThrow(() -> new IllegalStateException("abonnement introuvable"));
  }

  @Override
  public void deleteOwned(String endpointHash, long userId) {
    jdbc.sql("DELETE FROM push_subscription WHERE endpoint_hash = ? AND user_id = ?")
        .param(endpointHash)
        .param(userId)
        .update();
  }

  @Override
  public boolean deleteDevice(int id, long userId) {
    return jdbc.sql("DELETE FROM push_subscription WHERE id = ? AND user_id = ?")
            .param(id)
            .param(userId)
            .update()
        > 0;
  }

  @Override
  public void recordSuccess(long id, LocalDateTime now) {
    jdbc.sql("UPDATE push_subscription SET last_success_at = ? WHERE id = ?")
        .param(now)
        .param(id)
        .update();
  }

  @Override
  public void delete(long id) {
    jdbc.sql("DELETE FROM push_subscription WHERE id = ?").param(id).update();
  }
}
