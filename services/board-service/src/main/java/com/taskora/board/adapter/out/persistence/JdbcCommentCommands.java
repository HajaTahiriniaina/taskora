package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.in.ActorView;
import com.taskora.board.application.port.in.AttachmentView;
import com.taskora.board.application.port.in.CommentCreatedView;
import com.taskora.board.application.port.in.CommentView;
import com.taskora.board.application.port.in.UserView;
import com.taskora.board.application.port.out.AttachmentWriteDeniedException;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentFiles;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Écritures des commentaires (T4, B-ADR-16), dans la transaction du cas d'utilisation : verrou de
 * la carte, insertion du commentaire et de ses pièces jointes, relecture pour la réponse,
 * suppression (cascades InnoDB). Un refus de droit sur {@code attachment} (1142) devient {@link
 * AttachmentWriteDeniedException}.
 */
public class JdbcCommentCommands implements CommentCommandPort {
  /** {@code ER_TABLEACCESS_DENIED_ERROR}. */
  static final int MARIADB_TABLE_ACCESS_DENIED = 1142;

  private static final String USER_COLUMNS =
      "u.id AS uid, u.name AS uname, u.email AS uemail, u.avatar_color AS ucolor";

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  /**
   * Crée l'adapter.
   *
   * @param jdbc client JDBC (compte {@code board})
   * @param clock heure murale (relecture des dates)
   */
  public JdbcCommentCommands(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public boolean lockCard(CardId card) {
    return jdbc.sql("SELECT id FROM card WHERE id = ? FOR UPDATE")
        .param(card.value())
        .query((rs, n) -> rs.getInt("id"))
        .optional()
        .isPresent();
  }

  @Override
  public CommentId insertComment(
      CardId card, UserId author, String content, LocalDateTime createdAt) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO comment (content, created_at, card_id, author_id, external_author)"
                + " VALUES (?, ?, ?, ?, NULL)")
        .param(content)
        .param(createdAt)
        .param(card.value())
        .param(author.value())
        .update(keys);
    return new CommentId(generated(keys));
  }

  @Override
  public int insertAttachment(
      CardId card,
      UserId uploader,
      CommentId comment,
      CommentFiles.NewFile file,
      LocalDateTime createdAt) {
    KeyHolder keys = new GeneratedKeyHolder();
    try {
      jdbc.sql(
              "INSERT INTO attachment (name, storage_key, mime_type, size, created_at, card_id,"
                  + " uploader_id, comment_id, thumb_key, preview_key)"
                  + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, NULL)")
          .param(file.name())
          .param(file.key())
          .param(file.mimeType())
          .param(file.size())
          .param(createdAt)
          .param(card.value())
          .param(uploader.value())
          .param(comment.value())
          .update(keys);
    } catch (DataAccessException e) {
      if (isAccessDenied(e)) {
        throw new AttachmentWriteDeniedException(e);
      }
      throw e;
    }
    return generated(keys);
  }

  @Override
  public CommentCreatedView created(CommentId comment) {
    CommentView view =
        jdbc.sql(
                "SELECT cm.id, cm.content, cm.created_at, "
                    + USER_COLUMNS
                    + " FROM comment cm LEFT JOIN `user` u ON u.id = cm.author_id"
                    + " WHERE cm.id = ?")
            .param(comment.value())
            .query((rs, n) -> {
              UserView author = optionalUser(rs);
              return new CommentView(
                  rs.getInt("id"),
                  SqlRows.text(rs, "content"),
                  author == null ? null : ActorView.of(author),
                  clock.fromWall(SqlRows.wall(rs, "created_at")));
            })
            .optional()
            .orElseThrow(ResourceNotFoundException::new);
    List<AttachmentView> attachments =
        jdbc.sql(
                "SELECT a.id, a.name, a.storage_key, a.mime_type, a.size, a.thumb_key,"
                    + " a.comment_id, a.created_at, "
                    + USER_COLUMNS
                    + " FROM attachment a LEFT JOIN `user` u ON u.id = a.uploader_id"
                    + " WHERE a.comment_id = ? ORDER BY a.id")
            .param(comment.value())
            .query((rs, n) -> attachment(rs))
            .list();
    return new CommentCreatedView(view, attachments);
  }

  @Override
  public boolean deleteComment(CommentId comment) {
    return jdbc.sql("DELETE FROM comment WHERE id = ?").param(comment.value()).update() > 0;
  }

  private AttachmentView attachment(ResultSet rs) throws SQLException {
    String name = SqlRows.text(rs, "name");
    String key = SqlRows.text(rs, "storage_key");
    String thumb = rs.getString("thumb_key");
    return new AttachmentView(
        rs.getInt("id"),
        name,
        "/uploads/" + key,
        rs.getString("mime_type"),
        rs.getInt("size"),
        AttachmentRows.isImageKey(key),
        thumb == null || thumb.isEmpty() || "0".equals(thumb) ? null : "/uploads/" + thumb,
        AttachmentRows.ext(name, key),
        rs.getInt("comment_id"),
        optionalUser(rs),
        clock.fromWall(SqlRows.wall(rs, "created_at")));
  }

  /** Utilisateur d'une jointure externe : {@code null} si le compte n'existe plus. */
  private static @Nullable UserView optionalUser(ResultSet rs) throws SQLException {
    int id = rs.getInt("uid");
    if (rs.wasNull()) {
      return null;
    }
    return new UserView(
        id, SqlRows.text(rs, "uname"), SqlRows.text(rs, "uemail"), SqlRows.text(rs, "ucolor"));
  }

  private static int generated(KeyHolder keys) {
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant non renvoyé");
    }
    return key.intValue();
  }

  /** Erreur 1142 (droit {@code INSERT} absent sur la table). */
  private static boolean isAccessDenied(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql && sql.getErrorCode() == MARIADB_TABLE_ACCESS_DENIED) {
        return true;
      }
    }
    return false;
  }
}
