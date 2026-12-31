package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.CommentId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Fichiers d'un commentaire supprimé (SC-COMMENT-024) : squelette, rien n'est encore lu. */
public class JdbcCommentFileKeys implements CommentFileKeysPort {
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
    return Optional.empty();
  }

  @Override
  public List<AttachmentFileKeys> attachments(CommentId comment) {
    return List.of();
  }

  @Override
  public Set<String> stillUsed(Collection<String> objectIds) {
    return Set.copyOf(objectIds);
  }
}
