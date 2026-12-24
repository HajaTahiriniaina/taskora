package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.ImportCardPort;
import java.util.List;
import java.util.Objects;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Cartes et commentaires d'une copie Trello. Les droits de colonne sont ceux de {@code
 * ATTACHMENT_GRANT_TRELLO_FILES=on} ; sans eux, la copie échoue et rien n'est écrit.
 */
public class JdbcImportCard implements ImportCardPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcImportCard(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean cardBelongsTo(int cardId, int boardId) {
    return jdbc.sql("SELECT COUNT(*) FROM card WHERE id = ? AND board_id = ?")
            .param(cardId)
            .param(boardId)
            .query(Long.class)
            .single()
        > 0;
  }

  @Override
  public void setCoverIfAbsent(int cardId, int attachmentId) {
    jdbc.sql(
            "UPDATE card SET cover_attachment_id = ?, cover = NULL"
                + " WHERE id = ? AND cover_attachment_id IS NULL")
        .param(attachmentId)
        .param(cardId)
        .update();
  }

  @Override
  public List<Integer> idsCiting(Text text, int boardId, String fragment, int afterId, int limit) {
    String sql =
        switch (text) {
          case DESCRIPTION ->
              "SELECT id FROM card WHERE board_id = ? AND id > ? AND description LIKE ?"
                  + " ORDER BY id LIMIT ?";
          case COMMENT ->
              "SELECT m.id FROM comment m JOIN card c ON c.id = m.card_id WHERE c.board_id = ?"
                  + " AND m.id > ? AND m.content LIKE ? ORDER BY m.id LIMIT ?";
        };
    return jdbc.sql(sql)
        .param(boardId)
        .param(afterId)
        .param("%" + fragment + "%")
        .param(limit)
        .query((rs, n) -> rs.getInt(1))
        .list();
  }

  @Override
  public @Nullable String lock(Text text, int id) {
    String sql =
        switch (text) {
          case DESCRIPTION -> "SELECT description FROM card WHERE id = ? FOR UPDATE";
          case COMMENT -> "SELECT content FROM comment WHERE id = ? FOR UPDATE";
        };
    List<String> found =
        jdbc.sql(sql)
            .param(id)
            .query((rs, n) -> Objects.requireNonNullElse(rs.getString(1), ""))
            .list();
    return found.isEmpty() ? null : found.getFirst();
  }

  @Override
  public void update(Text text, int id, String value) {
    String sql =
        switch (text) {
          case DESCRIPTION -> "UPDATE card SET description = ? WHERE id = ?";
          case COMMENT -> "UPDATE comment SET content = ? WHERE id = ?";
        };
    jdbc.sql(sql).param(value).param(id).update();
  }
}
