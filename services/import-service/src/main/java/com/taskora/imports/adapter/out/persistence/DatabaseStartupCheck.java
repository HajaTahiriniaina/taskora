package com.taskora.imports.adapter.out.persistence;

import java.util.Arrays;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Contrôles au démarrage (I-ADR-1 point 3, I-ADR-6), avant toute migration. */
public class DatabaseStartupCheck {
  private final JdbcClient jdbc;

  /**
   * Crée le contrôle.
   *
   * @param jdbc accès JDBC (compte {@code import})
   */
  public DatabaseStartupCheck(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Refuse un serveur dont le {@code sql_mode} tronquerait les valeurs en silence. */
  public void verifySqlMode() {
    String sqlMode = jdbc.sql("SELECT @@sql_mode").query(String.class).optional().orElse("");
    if (Arrays.stream(sqlMode.split(",")).noneMatch("STRICT_TRANS_TABLES"::equals)) {
      throw new IllegalStateException(
          "sql_mode du serveur sans STRICT_TRANS_TABLES : démarrage refusé (I-ADR-1).");
    }
  }

  /**
   * Indique si le compte lit la file des fichiers.
   *
   * @return vrai si la lecture est accordée
   */
  public boolean canReadImportFiles() {
    try {
      jdbc.sql("SELECT id FROM trello_import_file LIMIT 0").query(Long.class).list();
      return true;
    } catch (DataAccessException e) {
      return false;
    }
  }
}
