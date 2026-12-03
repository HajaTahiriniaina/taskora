package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Données d'accès aux ressources enfants en <b>une</b> requête (B-ADR-3 points 1 et 7) : la
 * ressource, sa liste, son tableau et l'adhésion de l'appelant. Une ressource inexistante et celle
 * d'un tableau dont l'appelant n'est pas membre suivent le même chemin (même nombre de requêtes).
 */
public class JdbcChildAccessQuery implements ChildAccessQueryPort {
  /** Indicateurs de la liste et du tableau, communs aux deux requêtes. */
  private static final String PARENT_FLAGS =
      " l.deleted_at IS NOT NULL AS list_trashed, l.archived_at IS NOT NULL AS list_archived,"
          + " b.deleted_at IS NOT NULL AS board_trashed, m.role";

  private static final String MEMBERSHIP =
      " LEFT JOIN board_member m ON m.board_id = b.id AND m.user_id = ?";

  private static final String CARD_SQL =
      "SELECT c.board_id, c.deleted_at IS NOT NULL AS trashed,"
          + " c.archived_at IS NOT NULL AS archived,"
          + PARENT_FLAGS
          + " FROM card c JOIN board_list l ON l.id = c.list_id JOIN board b ON b.id = c.board_id"
          + MEMBERSHIP
          + " WHERE c.id = ?";

  private static final String LIST_SQL =
      "SELECT l.board_id, l.deleted_at IS NOT NULL AS trashed,"
          + " l.archived_at IS NOT NULL AS archived,"
          + PARENT_FLAGS
          + " FROM board_list l JOIN board b ON b.id = l.board_id"
          + MEMBERSHIP
          + " WHERE l.id = ?";

  private final JdbcClient jdbc;

  public JdbcChildAccessQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public ChildAccessView card(CardId card, UserId caller) {
    return load(CARD_SQL, card.value(), caller);
  }

  @Override
  public ChildAccessView list(ListId list, UserId caller) {
    return load(LIST_SQL, list.value(), caller);
  }

  private ChildAccessView load(String sql, int id, UserId caller) {
    return jdbc.sql(sql)
        .param(caller.value())
        .param(id)
        .query((rs, n) -> view(rs))
        .optional()
        .orElseGet(ChildAccessView::missing);
  }

  private static ChildAccessView view(ResultSet rs) throws SQLException {
    String role = rs.getString("role");
    return new ChildAccessView(
        true,
        new BoardId(rs.getInt("board_id")),
        role == null ? null : Role.fromStored(role),
        rs.getBoolean("trashed"),
        rs.getBoolean("archived"),
        rs.getBoolean("list_trashed"),
        rs.getBoolean("list_archived"),
        rs.getBoolean("board_trashed"));
  }
}
