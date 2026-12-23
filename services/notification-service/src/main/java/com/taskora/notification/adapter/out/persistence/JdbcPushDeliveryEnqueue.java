package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.PushDeliveryEnqueuePort;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lignes {@code notification.push_delivery} d'une création (N-ADR-6 point 2) : instants UTC à la
 * microseconde, dues tout de suite, expirées 24 h plus tard. Une seule instruction.
 */
public final class JdbcPushDeliveryEnqueue implements PushDeliveryEnqueuePort {
  private static final Duration LIFETIME = Duration.ofHours(24);

  private final JdbcClient jdbc;
  private final Clock clock;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   * @param clock horloge
   */
  public JdbcPushDeliveryEnqueue(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public void enqueue(List<Long> userIds, String payloadJson) {
    if (userIds.isEmpty()) {
      return;
    }
    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    LocalDateTime expiresAt = now.plus(LIFETIME);
    List<Object> params = new ArrayList<>(userIds.size() * 6);
    for (Long userId : userIds) {
      params.add(UUID.randomUUID().toString());
      params.add(userId);
      params.add(payloadJson);
      params.add(now);
      params.add(now);
      params.add(expiresAt);
    }
    String rows =
        String.join(",", Collections.nCopies(userIds.size(), "(?,?,?,'PENDING',0,?,?,?)"));
    jdbc.sql(
            "INSERT INTO notification.push_delivery (delivery_id, user_id, payload, status,"
                + " attempts, available_at, created_at, expires_at) VALUES "
                + rows)
        .params(params)
        .update();
  }
}
