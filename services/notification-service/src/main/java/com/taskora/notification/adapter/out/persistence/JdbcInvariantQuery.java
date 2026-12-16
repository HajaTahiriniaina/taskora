package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.InvariantQueryPort;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Squelette de T1 (BackTesteur) : compteurs V-N1 à V-N5 en lecture seule, à écrire par BackCodeur.
 */
public final class JdbcInvariantQuery implements InvariantQueryPort {

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC (session en lecture seule)
   */
  public JdbcInvariantQuery(JdbcClient jdbc) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Map<String, Long> counters() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
