package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Ligne de la miniature, sans jointure : ni appartenance ni corbeille (parité, T4). */
public class JdbcThumbnailCandidateQuery implements ThumbnailCandidateQueryPort {
  private static final String SQL =
      "SELECT storage_key, mime_type, thumb_key FROM attachment WHERE id = ?";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcThumbnailCandidateQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Candidate> findForThumbnail(int attachmentId) {
    return jdbc.sql(SQL)
        .param(attachmentId)
        .query((rs, n) ->
            new Candidate(
                Objects.requireNonNullElse(rs.getString("storage_key"), ""),
                Objects.requireNonNullElse(rs.getString("mime_type"), ""),
                rs.getString("thumb_key")))
        .optional();
  }
}
