package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.AttachmentWritePort;
import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/** Écritures sur {@code taskora.attachment}, requêtes paramétrées. */
public class JdbcAttachmentWrite implements AttachmentWritePort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcAttachmentWrite(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public int insert(
      int cardId,
      @Nullable Long uploaderId,
      String name,
      String storageKey,
      String mimeType,
      long size,
      @Nullable String thumbKey,
      LocalDateTime createdAt) {
    GeneratedKeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO attachment (card_id, uploader_id, name, storage_key, mime_type, size,"
                + " thumb_key, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
        .param(cardId)
        .param(uploaderId)
        .param(name)
        .param(storageKey)
        .param(mimeType)
        .param(size)
        .param(thumbKey)
        .param(createdAt)
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("no generated key");
    }
    return key.intValue();
  }

  @Override
  public int updateName(int id, String name) {
    return jdbc.sql("UPDATE attachment SET name = ? WHERE id = ?").param(name).param(id).update();
  }

  @Override
  public int updatePreviewKeyIfAbsent(int id, String previewKey) {
    return jdbc.sql(
            "UPDATE attachment SET preview_key = ? WHERE id = ?"
                + " AND (preview_key IS NULL OR preview_key IN ('', '0'))")
        .param(previewKey)
        .param(id)
        .update();
  }

  @Override
  public int delete(int id) {
    return jdbc.sql("DELETE FROM attachment WHERE id = ?").param(id).update();
  }
}
