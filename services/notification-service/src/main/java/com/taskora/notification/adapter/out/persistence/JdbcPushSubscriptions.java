package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.domain.push.PushTarget;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Adaptateur JDBC des abonnements Web Push (N-ADR-2 point 2). Squelette de T2. */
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}
