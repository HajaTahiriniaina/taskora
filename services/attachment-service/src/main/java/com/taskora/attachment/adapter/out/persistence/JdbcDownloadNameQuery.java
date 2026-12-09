package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.StorageKey;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Nom de téléchargement (A-ATT-13 point 2) : une requête paramétrée, sans {@code ORDER BY}, sans
 * cache, hors transaction ; la collation de la colonne rend la comparaison insensible à la casse.
 */
public class JdbcDownloadNameQuery implements DownloadNameQueryPort {
  private static final String SQL =
      "SELECT name, storage_key, preview_key, thumb_key FROM attachment"
          + " WHERE storage_key = ? OR preview_key = ? OR thumb_key = ? LIMIT 1";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcDownloadNameQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<AttachmentRow> findForDelivery(StorageKey key) {
    String value = key.value();
    return jdbc.sql(SQL)
        .param(value)
        .param(value)
        .param(value)
        .query((rs, n) ->
            new AttachmentRow(
                0,
                0,
                null,
                null,
                Objects.requireNonNullElse(rs.getString("name"), ""),
                Objects.requireNonNullElse(rs.getString("storage_key"), ""),
                "",
                0,
                rs.getString("thumb_key"),
                rs.getString("preview_key"),
                LocalDateTime.MIN,
                null))
        .optional();
  }
}
