package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lecture de {@code taskora.user} (quatre colonnes autorisées seulement, jamais {@code password}) ;
 * les comparaisons d'e-mail sont faites par MariaDB avec la collation de la colonne.
 */
public class JdbcUserDirectory implements UserDirectoryPort {
  private static final String COLUMNS = "SELECT id, email, name, avatar_color";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcUserDirectory(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<UserSummaryRow> findById(long id) {
    return jdbc.sql(COLUMNS + " FROM `user` WHERE id = ?")
        .param(id)
        .query((rs, n) -> summary(rs))
        .optional();
  }

  @Override
  public Optional<UserSummaryRow> findByEmail(String email) {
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

  private static UserSummaryRow summary(ResultSet rs) throws SQLException {
    return new UserSummaryRow(
        rs.getLong("id"), text(rs, "email"), text(rs, "name"), text(rs, "avatar_color"));
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    String value = rs.getString(column);
    return value == null ? "" : value;
  }
}
