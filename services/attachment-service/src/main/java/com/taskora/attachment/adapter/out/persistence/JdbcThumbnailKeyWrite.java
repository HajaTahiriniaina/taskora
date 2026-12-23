package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Mise à jour conditionnelle de {@code thumb_key}, seule colonne écrite (T4, DV-28). */
public class JdbcThumbnailKeyWrite implements ThumbnailKeyWritePort {
  private static final String SQL =
      "UPDATE attachment SET thumb_key = ? WHERE id = ?"
          + " AND (thumb_key IS NULL OR thumb_key IN ('', '0'))";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcThumbnailKeyWrite(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public int updateThumbKeyIfAbsent(int attachmentId, String thumbKey) {
    return jdbc.sql(SQL).param(thumbKey).param(attachmentId).update();
  }
}
