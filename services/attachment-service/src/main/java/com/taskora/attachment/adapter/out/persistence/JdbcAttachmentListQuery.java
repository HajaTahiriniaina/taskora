package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.AttachmentListQueryPort;
import com.taskora.attachment.domain.model.AttachmentRow;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Liste des pièces jointes d'une carte, auteur compris, en une requête sans cache. */
public class JdbcAttachmentListQuery implements AttachmentListQueryPort {
  private static final String SQL =
      "SELECT "
          + AttachmentRowMapping.COLUMNS
          + " FROM attachment a"
          + AttachmentRowMapping.UPLOADER_JOIN
          + " WHERE a.card_id = ? ORDER BY a.created_at DESC, a.id DESC";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcAttachmentListQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<AttachmentRow> forCard(int cardId) {
    return jdbc.sql(SQL).param(cardId).query((rs, n) -> AttachmentRowMapping.map(rs)).list();
  }
}
