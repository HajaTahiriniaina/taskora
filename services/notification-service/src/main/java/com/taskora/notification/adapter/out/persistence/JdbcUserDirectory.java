package com.taskora.notification.adapter.out.persistence;

/*
 * Adapté de JdbcUserDirectory d'attachment-service
 * (services/attachment-service/src/main/java/com/taskora/attachment/adapter/out/persistence/,
 * commit 4f34fa2), N-ADR-11 point 1. Différences : ligne package, imports, UserSummary.
 */

import com.taskora.notification.application.port.out.UserDirectoryPort;
import com.taskora.notification.domain.model.UserSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lecture de {@code taskora.user} (quatre colonnes autorisées seulement, jamais {@code password}) ;
 * les comparaisons d'e-mail sont faites par MariaDB avec la collation de la colonne.
 */
public final class JdbcUserDirectory implements UserDirectoryPort {
  private static final String COLUMNS = "SELECT id, email, name, avatar_color";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcUserDirectory(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<UserSummary> findById(long id) {
    return jdbc.sql(COLUMNS + " FROM `user` WHERE id = ?")
        .param(id)
        .query((rs, n) -> summary(rs))
        .optional();
  }

  @Override
  public Optional<UserSummary> findByEmail(String email) {
    return jdbc.sql(COLUMNS + " FROM `user` WHERE email = ?")
        .param(email)
        .query((rs, n) -> summary(rs))
        .optional();
  }

  /** Une seule requête : compte et égalité de l'e-mail selon la collation de la colonne. */
  @Override
  public Optional<MatchedUser> findByIdMatching(long id, String username) {
    return jdbc.sql(COLUMNS + ", email = ? AS matches FROM `user` WHERE id = ?")
        .param(username)
        .param(id)
        .query((rs, n) -> new MatchedUser(summary(rs), rs.getBoolean("matches")))
        .optional();
  }

  private static UserSummary summary(ResultSet rs) throws SQLException {
    return new UserSummary(
        rs.getInt("id"), text(rs, "name"), text(rs, "email"), text(rs, "avatar_color"));
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    String value = rs.getString(column);
    return value == null ? "" : value;
  }
}
