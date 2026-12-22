package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.domain.model.KnownUser;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Utilisateurs rapprochables (I-ADR-2, ID1), colonnes accordées au compte {@code import}. */
public class JdbcKnownUsers implements KnownUsersPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC (compte {@code import})
   */
  public JdbcKnownUsers(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<KnownUser> knownUsers(long ownerId) {
    List<KnownUser> out =
        new ArrayList<>(
            jdbc.sql("SELECT u.id, u.name FROM user u WHERE u.id = ?")
                .param(ownerId)
                .query((rs, row) -> user(rs))
                .list());
    out.addAll(
        jdbc.sql(
                "SELECT DISTINCT u.id, u.name FROM user u JOIN board_member m ON m.user_id = u.id"
                    + " WHERE m.board_id IN (SELECT board_id FROM board_member WHERE user_id = ?)"
                    + " AND u.id <> ? ORDER BY u.id")
            .params(ownerId, ownerId)
            .query((rs, row) -> user(rs))
            .list());
    return out;
  }

  private static KnownUser user(ResultSet rs) throws SQLException {
    return new KnownUser(rs.getLong("id"), Objects.toString(rs.getString("name"), ""));
  }
}
