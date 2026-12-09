package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.AttachmentAccessQueryPort;
import com.taskora.attachment.domain.model.AttachmentAccess;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Requête d'accès (A-ATT-6 point 2) : une seule lecture, sans cache ni transaction, identique pour
 * une pièce inexistante ou un non-membre (le rôle est nul sans ligne de membre).
 */
public class JdbcAttachmentAccessQuery implements AttachmentAccessQueryPort {
  private static final String SQL =
      "SELECT a.id, a.storage_key, a.size,"
          + " (c.deleted_at IS NOT NULL) AS card_trashed,"
          + " (l.deleted_at IS NOT NULL) AS list_trashed,"
          + " (lb.deleted_at IS NOT NULL) AS list_board_trashed,"
          + " (b.deleted_at IS NOT NULL) AS card_board_trashed,"
          + " m.role AS role"
          + " FROM attachment a"
          + " JOIN card c ON c.id = a.card_id"
          + " JOIN board_list l ON l.id = c.list_id"
          + " JOIN board lb ON lb.id = l.board_id"
          + " JOIN board b ON b.id = c.board_id"
          + " LEFT JOIN board_member m ON m.board_id = c.board_id AND m.user_id = ?"
          + " WHERE a.id = ?";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcAttachmentAccessQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<AttachmentAccess> findForAccess(long userId, int attachmentId) {
    return jdbc.sql(SQL)
        .param(userId)
        .param(attachmentId)
        .query((rs, n) ->
            new AttachmentAccess(
                rs.getLong("id"),
                Objects.requireNonNullElse(rs.getString("storage_key"), ""),
                rs.getLong("size"),
                rs.getBoolean("card_trashed"),
                rs.getBoolean("list_trashed"),
                rs.getBoolean("list_board_trashed"),
                rs.getBoolean("card_board_trashed"),
                rs.getString("role")))
        .optional();
  }
}
