package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Objects;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Colonnes et lecture d'une ligne {@code attachment} avec son auteur joint. */
final class AttachmentRowMapping {
  static final String COLUMNS =
      "a.id, a.card_id, a.uploader_id, a.comment_id, a.name, a.storage_key, a.mime_type, a.size,"
          + " a.thumb_key, a.preview_key, a.created_at,"
          + " u.id AS u_id, u.email AS u_email, u.name AS u_name, u.avatar_color AS u_color";

  static final String UPLOADER_JOIN = " LEFT JOIN `user` u ON u.id = a.uploader_id";

  private AttachmentRowMapping() {}

  static AttachmentRow map(ResultSet rs) throws SQLException {
    Long userId = nullableLong(rs, "u_id");
    UserSummaryRow uploader =
        userId == null
            ? null
            : new UserSummaryRow(
                userId, text(rs, "u_email"), text(rs, "u_name"), text(rs, "u_color"));
    return new AttachmentRow(
        rs.getLong("id"),
        rs.getLong("card_id"),
        nullableLong(rs, "uploader_id"),
        nullableLong(rs, "comment_id"),
        text(rs, "name"),
        text(rs, "storage_key"),
        text(rs, "mime_type"),
        rs.getLong("size"),
        rs.getString("thumb_key"),
        rs.getString("preview_key"),
        dateTime(rs, "created_at"),
        uploader);
  }

  private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
    LocalDateTime value = rs.getObject(column, LocalDateTime.class);
    if (value == null) {
      throw new SQLException("null value in a non-null column: " + column);
    }
    return value;
  }

  private static @Nullable Long nullableLong(ResultSet rs, String column) throws SQLException {
    long value = rs.getLong(column);
    return rs.wasNull() ? null : Long.valueOf(value);
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    return Objects.requireNonNullElse(rs.getString(column), "");
  }
}
