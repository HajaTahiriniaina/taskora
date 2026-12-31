package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.CommentId;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Fichiers d'un commentaire supprimé (SC-COMMENT-024) et usages d'un fichier dans toute la base
 * (aussi pour la purge, SC-TRASH-020), lus dans la transaction de la suppression avec les seuls
 * droits {@code SELECT} du compte {@code board}.
 *
 * <p>La recherche des usages est <b>une</b> requête, quel que soit le nombre de fichiers : toutes
 * les colonnes de {@code taskora} qui peuvent citer un fichier, sans filtre de tableau, d'archive
 * ni de corbeille. L'identifiant d'objet (32 chiffres hexadécimaux) est cherché seul, sans {@code
 * AAAA/MM/} : le JSON écrit par Symfony échappe les barres obliques ({@code \/}). MariaDB ne rend
 * que les textes qui contiennent une suite de 32 chiffres hexadécimaux ; la comparaison se fait ici
 * en un seul parcours. Comparer chaque fichier à chaque texte en SQL prend une minute pour un
 * tableau de 12 000 fichiers (SC-TRASH-023).
 */
public class JdbcCommentFileKeys implements CommentFileKeysPort {
  /** Longueur d'un identifiant d'objet ({@code UploadKey#objectId}). */
  private static final int ID_LENGTH = 32;

  /** Lignes lues par aller-retour : les textes ne sont jamais tous en mémoire. */
  private static final int FETCH_SIZE = 500;

  private static final String CITING_TEXTS =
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
      )
      SELECT txt FROM source WHERE txt REGEXP '[0-9a-f]{32}'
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
    Set<String> wanted = Set.copyOf(objectIds);
    Set<String> used = new HashSet<>();
    jdbc.sql(CITING_TEXTS)
        .withFetchSize(FETCH_SIZE)
        .query(rs -> {
          collectCited(SqlRows.text(rs, "txt"), wanted, used);
        });
    return used;
  }

  /** Ajoute à {@code used} les identifiants cherchés présents dans le texte (à l'octet près). */
  private static void collectCited(String text, Set<String> wanted, Set<String> used) {
    int run = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      run = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') ? run + 1 : 0;
      if (run >= ID_LENGTH) {
        String id = text.substring(i + 1 - ID_LENGTH, i + 1);
        if (wanted.contains(id)) {
          used.add(id);
        }
      }
    }
  }
}
