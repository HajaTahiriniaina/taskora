package com.taskora.notification.adapter.out.persistence;

import java.util.Arrays;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Contrôle au démarrage (N-ADR-1 point 3, B-ADR-1 point 5) : le {@code sql_mode} du serveur
 * contient {@code STRICT_TRANS_TABLES}, sinon le service refuse de démarrer, avec un message sans
 * donnée.
 */
public class DatabaseStartupCheck {
  private final JdbcClient jdbc;

  /**
   * Crée le contrôle.
   *
   * @param jdbc accès JDBC (compte {@code notification})
   */
  public DatabaseStartupCheck(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Lève une exception si le mode SQL du serveur ne convient pas. */
  public void verify() {
    String sqlMode =
        jdbc.sql("SELECT @@sql_mode")
            .query(String.class)
            .optional()
            .filter(Objects::nonNull)
            .orElse("");
    if (Arrays.stream(sqlMode.split(",")).noneMatch("STRICT_TRANS_TABLES"::equals)) {
      throw new IllegalStateException(
          "sql_mode du serveur sans STRICT_TRANS_TABLES : démarrage refusé (N-ADR-1).");
    }
  }
}
