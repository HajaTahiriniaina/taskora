package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.domain.model.AttachmentAccess;
import com.taskora.attachment.domain.model.ManagedAttachment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Requêtes d'accès de T2 (A-ATT-6), colonnes du §4.4 seulement, sans cache ni transaction. */
public class JdbcCardManageQuery implements CardManageQueryPort {
  private static final String FLAGS =
      " (c.deleted_at IS NOT NULL) AS card_trashed,"
          + " (l.deleted_at IS NOT NULL) AS list_trashed,"
          + " (lb.deleted_at IS NOT NULL) AS list_board_trashed,"
          + " (b.deleted_at IS NOT NULL) AS card_board_trashed,"
          + " m.role AS role";

  private static final String JOINS =
      " JOIN board_list l ON l.id = c.list_id"
          + " JOIN board lb ON lb.id = l.board_id"
          + " JOIN board b ON b.id = c.board_id"
          + " LEFT JOIN board_member m ON m.board_id = c.board_id AND m.user_id = ?";

  private static final String CARD_SQL =
      "SELECT" + FLAGS + " FROM card c" + JOINS + " WHERE c.id = ?";

  private static final String ATTACHMENT_SQL =
      "SELECT "
          + AttachmentRowMapping.COLUMNS
          + ","
          + FLAGS
          + " FROM attachment a"
          + " JOIN card c ON c.id = a.card_id"
          + JOINS
          + AttachmentRowMapping.UPLOADER_JOIN
          + " WHERE a.id = ?";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcCardManageQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<AttachmentAccess> findCardAccess(long userId, int cardId) {
    return jdbc.sql(CARD_SQL)
        .param(userId)
        .param(cardId)
        .query((rs, n) -> access(rs, 0L, "", 0L))
        .optional();
  }

  @Override
  public Optional<ManagedAttachment> findAttachment(long userId, int attachmentId) {
    return jdbc.sql(ATTACHMENT_SQL)
        .param(userId)
        .param(attachmentId)
        .query((rs, n) ->
            new ManagedAttachment(
                access(
                    rs,
                    rs.getLong("id"),
                    Objects.requireNonNullElse(rs.getString("storage_key"), ""),
                    rs.getLong("size")),
                AttachmentRowMapping.map(rs)))
        .optional();
  }

  private static AttachmentAccess access(ResultSet rs, long id, String key, long size)
      throws SQLException {
    return new AttachmentAccess(
        id,
        key,
        size,
        rs.getBoolean("card_trashed"),
        rs.getBoolean("list_trashed"),
        rs.getBoolean("list_board_trashed"),
        rs.getBoolean("card_board_trashed"),
        rs.getString("role"));
  }
}
