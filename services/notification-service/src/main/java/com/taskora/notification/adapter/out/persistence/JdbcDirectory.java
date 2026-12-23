package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.DirectoryPort;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lectures croisées de {@code taskora}, limitées aux colonnes accordées au compte {@code
 * notification}. Comme Symfony ({@code find}), un tableau ou une carte à la corbeille existe
 * encore.
 */
public final class JdbcDirectory implements DirectoryPort {
  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcDirectory(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<String> boardTitle(long boardId) {
    if (!isInt(boardId)) {
      return Optional.empty();
    }
    return jdbc.sql("SELECT title FROM board WHERE id = ?")
        .param(boardId)
        .query((rs, n) -> String.valueOf(rs.getString("title")))
        .optional();
  }

  @Override
  public boolean cardExists(long cardId) {
    return isInt(cardId)
        && jdbc.sql("SELECT id FROM card WHERE id = ?")
            .param(cardId)
            .query(Long.class)
            .optional()
            .isPresent();
  }

  @Override
  public Set<Long> existingUsers(Set<Long> ids) {
    List<Long> candidates = ids.stream().filter(JdbcDirectory::isInt).toList();
    if (candidates.isEmpty()) {
      return Set.of();
    }
    String placeholders = String.join(",", Collections.nCopies(candidates.size(), "?"));
    return jdbc.sql("SELECT id FROM `user` WHERE id IN (" + placeholders + ")")
        .params(List.<Object>copyOf(candidates))
        .query((rs, n) -> rs.getLong("id"))
        .set();
  }

  private static boolean isInt(long id) {
    return id >= 1 && id <= Integer.MAX_VALUE;
  }
}
