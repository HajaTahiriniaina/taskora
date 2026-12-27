package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.BoardAccessPort;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Lecture du rôle avec les seules colonnes accordées au compte {@code import}. */
public class JdbcBoardAccess implements BoardAccessPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcBoardAccess(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<String> role(long boardId, long userId) {
    return jdbc.sql(
            "SELECT m.role FROM taskora.board_member m"
                + " JOIN taskora.board b ON b.id = m.board_id"
                + " WHERE m.board_id = ? AND m.user_id = ? AND b.deleted_at IS NULL")
        .params(boardId, userId)
        .query((rs, row) -> Objects.requireNonNullElse(rs.getString(1), ""))
        .optional();
  }
}
