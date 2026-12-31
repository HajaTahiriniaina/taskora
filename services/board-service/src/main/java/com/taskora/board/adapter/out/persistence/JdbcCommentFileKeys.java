package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.CommentId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fichiers d'un commentaire supprimé (SC-COMMENT-024), lus dans la transaction de la suppression
 * avec les seuls droits {@code SELECT} du compte {@code board}.
 *
 * <p>La recherche des usages est <b>une</b> requête, quel que soit le nombre de fichiers : toutes
 * les colonnes de {@code taskora} qui peuvent citer un fichier, sans filtre de tableau, d'archive
 * ni de corbeille. L'identifiant d'objet (32 chiffres hexadécimaux) est cherché seul, sans {@code
 * AAAA/MM/} : le JSON écrit par Symfony échappe les barres obliques ({@code \/}). Un texte sans
 * aucune suite de 32 chiffres hexadécimaux est écarté d'abord, une seule fois.
 */
public class JdbcCommentFileKeys implements CommentFileKeysPort {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final String STILL_USED =
      """
      WITH source AS (
        SELECT CONCAT_WS(' ', storage_key, thumb_key, preview_key) AS txt FROM attachment
        UNION ALL SELECT content FROM comment
        UNION ALL SELECT title FROM card
        UNION ALL SELECT description FROM card
        UNION ALL SELECT title FROM board
        UNION ALL SELECT description FROM board
        UNION ALL SELECT title FROM board_list
        UNION ALL SELECT content FROM checklist_item
        UNION ALL SELECT name FROM custom_field
        UNION ALL SELECT options FROM custom_field
        UNION ALL SELECT value FROM custom_field_value
        UNION ALL SELECT name FROM label
        UNION ALL SELECT data FROM activity
        UNION ALL SELECT url FROM trello_import_file
      ), cited AS (
        SELECT txt FROM source WHERE txt REGEXP '[0-9a-f]{32}'
      )
      SELECT DISTINCT o.id
      FROM cited
      JOIN JSON_TABLE(?, '$[*]' COLUMNS (id VARCHAR(32) PATH '$')) o
        ON LOCATE(BINARY o.id, cited.txt) > 0
      """;

  private final JdbcClient jdbc;

  /**
   * Crée l'adapter.
   *
   * @param jdbc client JDBC (compte {@code board})
   */
  public JdbcCommentFileKeys(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<String> content(CommentId comment) {
    return jdbc.sql("SELECT content FROM comment WHERE id = ?")
        .param(comment.value())
        .query((rs, n) -> SqlRows.text(rs, "content"))
        .optional();
  }

  @Override
  public List<AttachmentFileKeys> attachments(CommentId comment) {
    return jdbc.sql(
            "SELECT id, storage_key, thumb_key, preview_key FROM attachment WHERE comment_id = ?"
                + " ORDER BY id")
        .param(comment.value())
        .query((rs, n) ->
            new AttachmentFileKeys(
                rs.getLong("id"),
                rs.getString("storage_key"),
                rs.getString("thumb_key"),
                rs.getString("preview_key")))
        .list();
  }

  @Override
  public Set<String> stillUsed(Collection<String> objectIds) {
    if (objectIds.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(
        jdbc.sql(STILL_USED)
            .param(JSON.writeValueAsString(objectIds))
            .query((rs, n) -> SqlRows.text(rs, "id"))
            .list());
  }
}
