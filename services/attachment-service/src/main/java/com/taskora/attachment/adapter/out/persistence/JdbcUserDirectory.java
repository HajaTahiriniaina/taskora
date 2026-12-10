package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.exception.TokenRejection;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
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
  public UserSummaryRow lookup(@Nullable Integer uid, @Nullable String username) {
    if (uid != null && username != null) {
      // Une seule requête : compte et égalité de l'e-mail selon la collation de la colonne.
      Optional<Boolean> matches =
          jdbc.sql("SELECT email = ? AS matches FROM `user` WHERE id = ?")
              .param(username)
              .param(uid)
              .query((rs, n) -> rs.getBoolean("matches"))
              .optional();
      if (matches.isEmpty()) {
        throw new TokenRejectedException(TokenRejection.UNKNOWN_ACCOUNT);
      }
      if (!matches.get()) {
        throw new TokenRejectedException(TokenRejection.INVALID);
      }
      return byId(uid);
    }
    if (uid != null) {
      return byId(uid);
    }
    if (username != null) {
      return jdbc.sql(COLUMNS + " FROM `user` WHERE email = ?")
          .param(username)
          .query((rs, n) -> summary(rs))
          .optional()
          .orElseThrow(() -> new TokenRejectedException(TokenRejection.UNKNOWN_ACCOUNT));
    }
    throw new TokenRejectedException(TokenRejection.NO_USERNAME);
  }

  @Override
  public Optional<UserSummaryRow> findById(long id) {
    throw new UnsupportedOperationException("M1 : à implémenter par BackCodeur");
  }

  @Override
  public Optional<UserSummaryRow> findByEmail(String email) {
    throw new UnsupportedOperationException("M1 : à implémenter par BackCodeur");
  }

  @Override
  public Optional<MatchedUser> findByIdMatching(long id, String username) {
    throw new UnsupportedOperationException("M1 : à implémenter par BackCodeur");
  }

  private UserSummaryRow byId(long id) {
    return jdbc.sql(COLUMNS + " FROM `user` WHERE id = ?")
        .param(id)
        .query((rs, n) -> summary(rs))
        .optional()
        .orElseThrow(() -> new TokenRejectedException(TokenRejection.UNKNOWN_ACCOUNT));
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
