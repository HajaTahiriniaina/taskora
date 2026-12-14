package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashAccessView;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Requêtes d'accès de la suppression définitive (B-ADR-17 point 2), hors transaction : <b>une</b>
 * requête par élément, la même pour un élément inexistant et pour un tableau dont l'appelant n'est
 * pas membre (B-ADR-3).
 */
public class JdbcTrashAccessQuery implements TrashAccessQueryPort {
  private static final String MEMBERSHIP =
      " LEFT JOIN board_member m ON m.board_id = b.id AND m.user_id = ?";

  private static final String CARD_SQL =
      "SELECT c.board_id, c.deleted_at IS NOT NULL AS trashed,"
          + " b.deleted_at IS NOT NULL AS board_trashed, m.role"
          + " FROM card c JOIN board b ON b.id = c.board_id"
          + MEMBERSHIP
          + " WHERE c.id = ?";

  private static final String LIST_SQL =
      "SELECT l.board_id, l.deleted_at IS NOT NULL AS trashed,"
          + " b.deleted_at IS NOT NULL AS board_trashed, m.role"
          + " FROM board_list l JOIN board b ON b.id = l.board_id"
          + MEMBERSHIP
          + " WHERE l.id = ?";

  private static final String BOARD_SQL =
      "SELECT b.id AS board_id, b.deleted_at IS NOT NULL AS trashed,"
          + " b.deleted_at IS NOT NULL AS board_trashed, m.role"
          + " FROM board b"
          + MEMBERSHIP
          + " WHERE b.id = ?";

  private final JdbcClient jdbc;

  /**
   * Crée la requête.
   *
   * @param jdbc accès JDBC
   */
  public JdbcTrashAccessQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public TrashAccessView card(CardId id, UserId caller) {
    return load(CARD_SQL, id.value(), caller);
  }

  @Override
  public TrashAccessView list(ListId id, UserId caller) {
    return load(LIST_SQL, id.value(), caller);
  }

  @Override
  public TrashAccessView board(BoardId id, UserId caller) {
    return load(BOARD_SQL, id.value(), caller);
  }

  private TrashAccessView load(String sql, int id, UserId caller) {
    return jdbc.sql(sql)
        .param(caller.value())
        .param(id)
        .query((rs, n) -> {
          String role = rs.getString("role");
          return new TrashAccessView(
              true,
              rs.getBoolean("trashed"),
              new BoardId(rs.getInt("board_id")),
              rs.getBoolean("board_trashed"),
              role == null ? null : Role.fromStored(role));
        })
        .optional()
        .orElseGet(() -> new TrashAccessView(false, false, null, false, null));
  }
}
