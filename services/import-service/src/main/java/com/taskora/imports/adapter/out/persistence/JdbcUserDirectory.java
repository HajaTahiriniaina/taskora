package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.UserDirectoryPort;
import com.taskora.imports.domain.model.KnownUser;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lecture de {@code taskora.user} (colonnes {@code id}, {@code name}, {@code email} accordées au
 * compte {@code import}) ; les e-mails sont comparés par MariaDB avec la collation de la colonne.
 */
public class JdbcUserDirectory implements UserDirectoryPort {
  private static final String COLUMNS = "SELECT id, name";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC (compte {@code import})
   */
  public JdbcUserDirectory(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<KnownUser> findById(long id) {
    return jdbc.sql(COLUMNS + " FROM user WHERE id = ?")
        .param(id)
        .query((rs, row) -> user(rs))
        .optional();
  }

  @Override
  public Optional<KnownUser> findByEmail(String email) {
    return jdbc.sql(COLUMNS + " FROM user WHERE email = ?")
        .param(email)
        .query((rs, row) -> user(rs))
        .optional();
  }

  @Override
  public Optional<MatchedUser> findByIdMatching(long id, String username) {
    return jdbc.sql(COLUMNS + ", email = ? AS matches FROM user WHERE id = ?")
        .params(username, id)
        .query((rs, row) -> new MatchedUser(user(rs), rs.getBoolean("matches")))
        .optional();
  }

  private static KnownUser user(ResultSet rs) throws SQLException {
    return new KnownUser(rs.getLong("id"), Objects.toString(rs.getString("name"), ""));
  }
}
