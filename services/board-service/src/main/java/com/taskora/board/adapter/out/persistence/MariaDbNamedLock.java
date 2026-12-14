package com.taskora.board.adapter.out.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.Executor;
import javax.sql.DataSource;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Verrou nommé MariaDB commun aux deux implémentations de la purge ({@code taskora.trash-purge}),
 * tenu sur une connexion <b>dédiée</b> pendant toute la passe, hors de toute transaction : la
 * connexion n'est jamais utilisée pour autre chose et n'est rendue qu'après {@code RELEASE_LOCK}.
 * Seule classe qui nomme les fonctions de verrou de MariaDB (T5ArchitectureTest). Aucun droit
 * particulier requis.
 */
public class MariaDbNamedLock {
  static final String NAME = "taskora.trash-purge";

  private static final Logger LOG = LoggerFactory.getLogger(MariaDbNamedLock.class);
  private static final Executor DIRECT = Runnable::run;

  private final DataSource dataSource;
  private @Nullable Connection held;

  /**
   * Crée le verrou.
   *
   * @param dataSource source des connexions
   */
  public MariaDbNamedLock(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  /**
   * Tente de prendre le verrou, sans attente.
   *
   * @return vrai si pris
   */
  public synchronized boolean tryAcquire() {
    release();
    Connection connection = null;
    try {
      connection = dataSource.getConnection();
      connection.setAutoCommit(true);
      if (queryInt(connection, "SELECT GET_LOCK(?, 0)") == 1) {
        held = connection;
        return true;
      }
    } catch (SQLException e) {
      LOG.warn(
          "Verrou nommé de la purge : prise impossible (sqlState={})",
          String.valueOf(e.getSQLState()));
    }
    close(connection);
    return false;
  }

  /**
   * Contrôle que le verrou est toujours détenu par la connexion dédiée ({@code IS_USED_LOCK} égal à
   * {@code CONNECTION_ID}).
   *
   * @return faux si le verrou a été perdu (connexion fermée par le serveur, libération)
   */
  public synchronized boolean stillHeld() {
    Connection connection = held;
    if (connection == null) {
      return false;
    }
    try {
      return queryInt(connection, "SELECT IS_USED_LOCK(?) = CONNECTION_ID()") == 1;
    } catch (SQLException e) {
      LOG.warn(
          "Verrou nommé de la purge : contrôle impossible (sqlState={})",
          String.valueOf(e.getSQLState()));
      return false;
    }
  }

  /** Libère le verrou et ferme la connexion dédiée. */
  public synchronized void release() {
    Connection connection = held;
    held = null;
    if (connection == null) {
      return;
    }
    boolean released = false;
    try {
      queryInt(connection, "SELECT RELEASE_LOCK(?)");
      released = true;
    } catch (SQLException e) {
      LOG.warn(
          "Verrou nommé de la purge : libération impossible (sqlState={})",
          String.valueOf(e.getSQLState()));
    } finally {
      if (released) {
        close(connection);
      } else {
        abort(connection);
      }
    }
  }

  private static int queryInt(Connection connection, String sql) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, NAME);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  private static void close(@Nullable Connection connection) {
    if (connection == null) {
      return;
    }
    try {
      connection.close();
    } catch (SQLException e) {
      LOG.debug("Fermeture de la connexion dédiée : sqlState={}", String.valueOf(e.getSQLState()));
    }
  }

  /** Ferme la connexion physique : le serveur libère alors le verrou avec la session. */
  private static void abort(Connection connection) {
    try {
      connection.abort(DIRECT);
    } catch (SQLException e) {
      LOG.debug("Abandon de la connexion dédiée : sqlState={}", String.valueOf(e.getSQLState()));
      close(connection);
    }
  }
}
