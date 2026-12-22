package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.PushDeliveryQueuePort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * File {@code notification.push_delivery} : instants en UTC, à la microseconde. Le nombre de lignes
 * <b>trouvées</b> fait foi ({@code useAffectedRows=false}, défaut du pilote).
 *
 * <p>{@code available_at} porte l'échéance d'envoi (ou le jeton de bail) d'une ligne {@code
 * PENDING}, et la date de l'état final d'une ligne {@code DONE} ou {@code FAILED} : toute lecture
 * d'une échéance filtre sur {@code status = 'PENDING'}.
 */
public final class JdbcPushDeliveryQueue implements PushDeliveryQueuePort {
  private static final String HELD = " WHERE id = ? AND status = 'PENDING' AND available_at = ?";

  private final JdbcClient jdbc;
  private final Clock clock;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   * @param clock horloge, qui date l'état final
   */
  public JdbcPushDeliveryQueue(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public Claim claim(Instant now, Duration lease, int limit) {
    Instant token = now.plus(lease);
    List<Delivery> due =
        jdbc.sql(
                "SELECT id, user_id, subscription_id, payload, attempts, expires_at"
                    + " FROM notification.push_delivery"
                    + " WHERE status = 'PENDING' AND available_at <= ?"
                    + " ORDER BY available_at, id LIMIT ? FOR UPDATE SKIP LOCKED")
            .param(utc(now))
            .param(limit)
            .query((rs, n) -> delivery(rs))
            .list();
    if (!due.isEmpty()) {
      jdbc.sql("UPDATE notification.push_delivery SET available_at = :token WHERE id IN (:ids)")
          .param("token", utc(token))
          .param("ids", due.stream().map(Delivery::id).toList())
          .update();
    }
    return new Claim(token, due);
  }

  private static Delivery delivery(ResultSet rs) throws SQLException {
    long subscription = rs.getLong("subscription_id");
    Long subscriptionId = rs.wasNull() ? null : subscription;
    LocalDateTime expiresAt = rs.getObject("expires_at", LocalDateTime.class);
    String payload = rs.getString("payload");
    if (expiresAt == null || payload == null) {
      throw new SQLException("push_delivery : colonne obligatoire NULL");
    }
    return new Delivery(
        rs.getLong("id"),
        rs.getLong("user_id"),
        subscriptionId,
        payload,
        rs.getInt("attempts"),
        expiresAt.toInstant(ZoneOffset.UTC));
  }

  @Override
  public boolean complete(long id, Instant token) {
    return jdbc.sql(
                "UPDATE notification.push_delivery SET status = 'DONE', available_at = ?" + HELD)
            .param(finalAt())
            .param(id)
            .param(utc(token))
            .update()
        > 0;
  }

  @Override
  public boolean reschedule(
      long id, Instant token, int attempts, Instant availableAt, @Nullable String lastError) {
    return jdbc.sql(
                "UPDATE notification.push_delivery SET attempts = ?, available_at = ?,"
                    + " last_error = ?"
                    + HELD)
            .param(attempts)
            .param(utc(availableAt))
            .param(lastError)
            .param(id)
            .param(utc(token))
            .update()
        > 0;
  }

  @Override
  public boolean fail(long id, Instant token, String lastError) {
    return jdbc.sql(
                "UPDATE notification.push_delivery SET status = 'FAILED', available_at = ?,"
                    + " last_error = ?"
                    + HELD)
            .param(finalAt())
            .param(lastError)
            .param(id)
            .param(utc(token))
            .update()
        > 0;
  }

  @Override
  public void addChild(Delivery parent, Child child) {
    jdbc.sql(
            "INSERT INTO notification.push_delivery (delivery_id, user_id, subscription_id,"
                + " payload, status, attempts, available_at, created_at, expires_at, last_error)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
        .param(UUID.randomUUID().toString())
        .param(parent.userId())
        .param(child.subscriptionId())
        .param(parent.payloadJson())
        .param(child.status().name())
        .param(child.attempts())
        .param(utc(child.availableAt()))
        .param(utc(child.createdAt()))
        .param(utc(parent.expiresAt()))
        .param(child.lastError())
        .update();
  }

  @Override
  public int abandonPending() {
    return jdbc.sql(
            "UPDATE notification.push_delivery SET status = 'FAILED', available_at = ?,"
                + " last_error = 'abandoned' WHERE status = 'PENDING'")
        .param(finalAt())
        .update();
  }

  @Override
  public long countPending() {
    return Objects.requireNonNull(
        jdbc.sql("SELECT COUNT(*) FROM notification.push_delivery WHERE status = 'PENDING'")
            .query(Long.class)
            .single());
  }

  @Override
  public int deleteFinishedBefore(Instant limit) {
    return jdbc.sql(
            "DELETE FROM notification.push_delivery"
                + " WHERE status IN ('DONE', 'FAILED') AND available_at < ?")
        .param(utc(limit))
        .update();
  }

  private LocalDateTime finalAt() {
    return utc(clock.instant().truncatedTo(ChronoUnit.MICROS));
  }

  private static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
