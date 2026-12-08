package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.LabelId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;
import com.taskora.board.domain.policy.CommentAccessView;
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

  /** Enfant rattaché directement au tableau (étiquette, champ) : seule la corbeille du tableau. */
  private static final String BOARD_CHILD_FLAGS =
      "SELECT x.board_id, FALSE AS trashed, FALSE AS archived, FALSE AS list_trashed,"
          + " FALSE AS list_archived, b.deleted_at IS NOT NULL AS board_trashed, m.role FROM ";

  private static final String BOARD_CHILD_JOIN =
      " x JOIN board b ON b.id = x.board_id" + MEMBERSHIP + " WHERE x.id = ?";

  private static final String LABEL_SQL = BOARD_CHILD_FLAGS + "label" + BOARD_CHILD_JOIN;

  private static final String FIELD_SQL = BOARD_CHILD_FLAGS + "custom_field" + BOARD_CHILD_JOIN;

  /** Élément de checklist : indicateurs de sa carte, de sa liste et de son tableau. */
  private static final String ITEM_SQL =
      "SELECT c.board_id, c.deleted_at IS NOT NULL AS trashed,"
          + " c.archived_at IS NOT NULL AS archived,"
          + PARENT_FLAGS
          + " FROM checklist_item i JOIN card c ON c.id = i.card_id"
          + " JOIN board_list l ON l.id = c.list_id JOIN board b ON b.id = c.board_id"
          + MEMBERSHIP
          + " WHERE i.id = ?";

  /** Commentaire : indicateurs de sa carte, de sa liste et de son tableau, auteur et carte. */
  private static final String COMMENT_SQL =
      "SELECT c.board_id, c.deleted_at IS NOT NULL AS trashed,"
          + " c.archived_at IS NOT NULL AS archived,"
          + PARENT_FLAGS
          + ", cm.author_id, cm.card_id"
          + " FROM comment cm JOIN card c ON c.id = cm.card_id"
          + " JOIN board_list l ON l.id = c.list_id JOIN board b ON b.id = c.board_id"
          + MEMBERSHIP
          + " WHERE cm.id = ?";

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

  @Override
  public ChildAccessView label(LabelId label, UserId caller) {
    return load(LABEL_SQL, label.value(), caller);
  }

  @Override
  public ChildAccessView customField(CustomFieldId field, UserId caller) {
    return load(FIELD_SQL, field.value(), caller);
  }

  @Override
  public ChildAccessView checklistItem(ChecklistItemId item, UserId caller) {
    return load(ITEM_SQL, item.value(), caller);
  }

  @Override
  public CommentAccessView comment(CommentId comment, UserId caller) {
    return jdbc.sql(COMMENT_SQL)
        .param(caller.value())
        .param(comment.value())
        .query((rs, n) -> {
          int author = rs.getInt("author_id");
          UserId authorId = rs.wasNull() ? null : new UserId(author);
          return new CommentAccessView(view(rs), authorId, new CardId(rs.getInt("card_id")));
        })
        .optional()
        .orElseGet(() -> new CommentAccessView(ChildAccessView.missing(), null, null));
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
