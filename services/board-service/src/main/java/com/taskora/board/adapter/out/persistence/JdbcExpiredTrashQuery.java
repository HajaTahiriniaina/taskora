package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Sélection des éléments échus (B-ADR-17 point 5) : {@code deleted_at < ?} strict, pagination par
 * identifiant, jamais d'élément vivant ({@code NULL < x} est inconnu). Requêtes paramétrées ; le
 * seuil est une heure murale de Paris ({@code LegacyTrashClock#purgeBound}).
 */
public class JdbcExpiredTrashQuery implements ExpiredTrashQueryPort {
  private static final String BOARDS =
      "SELECT id FROM board WHERE deleted_at < ? AND id > ? ORDER BY id LIMIT ?";
  private static final String LISTS =
      "SELECT id FROM board_list WHERE deleted_at < ? AND id > ? ORDER BY id LIMIT ?";
  private static final String CARDS =
      "SELECT id FROM card WHERE deleted_at < ? AND id > ? ORDER BY id LIMIT ?";

  private final JdbcClient jdbc;

  /**
   * Crée la requête.
   *
   * @param jdbc accès JDBC
   */
  public JdbcExpiredTrashQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Integer> expiredBoards(LocalDateTime bound, int afterId, int limit) {
    return select(BOARDS, bound, afterId, limit);
  }

  @Override
  public List<Integer> expiredLists(LocalDateTime bound, int afterId, int limit) {
    return select(LISTS, bound, afterId, limit);
  }

  @Override
  public List<Integer> expiredCards(LocalDateTime bound, int afterId, int limit) {
    return select(CARDS, bound, afterId, limit);
  }

  private List<Integer> select(String sql, LocalDateTime bound, int afterId, int limit) {
    return jdbc.sql(sql)
        .param(bound)
        .param(afterId)
        .param(limit)
        .query((rs, n) -> rs.getInt("id"))
        .list();
  }
}
