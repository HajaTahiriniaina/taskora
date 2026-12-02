package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.application.port.out.CardSearchPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardFilter;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Recherche des cartes ouvertes (B-ADR-8, B-ADR-14 points 4 et 5) : une requête par opération, quel
 * que soit le nombre de listes ou de cartes. Filtres : {@link CardFilterSql} (fragments constants,
 * valeurs liées). Tri {@code position, id} (R8) ; pages d'un chargement groupé par {@code
 * ROW_NUMBER() OVER (PARTITION BY list_id ORDER BY position, id)}.
 */
public class JdbcCardSearch implements CardSearchPort {
  /** Cartes ouvertes : ni archivées ni dans la corbeille. */
  private static final String OPEN_CARD = "c.archived_at IS NULL AND c.deleted_at IS NULL";

  private final JdbcClient jdbc;
  private final Clock clock;

  public JdbcCardSearch(JdbcClient jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public List<Integer> openListIds(BoardId board) {
    return jdbc.sql(
            "SELECT l.id FROM board_list l WHERE l.board_id = :board"
                + " AND l.archived_at IS NULL AND l.deleted_at IS NULL ORDER BY l.position, l.id")
        .param("board", board.value())
        .query((rs, n) -> rs.getInt("id"))
        .list();
  }

  @Override
  public List<CardId> pageIds(
      ListId list, CardFilter filter, UserId caller, long offset, int limit) {
    CardFilterSql sql = CardFilterSql.of(filter, caller.value(), clock.instant());
    return jdbc.sql(
            "SELECT c.id FROM card c WHERE c.list_id = :list AND "
                + OPEN_CARD
                + sql.where()
                + " ORDER BY c.position, c.id LIMIT :limit OFFSET :offset")
        .param("list", list.value())
        .params(sql.parameters())
        .param("limit", limit)
        .param("offset", offset)
        .query((rs, n) -> new CardId(rs.getInt("id")))
        .list();
  }

  @Override
  public Map<ListId, Long> totals(List<ListId> lists, CardFilter filter, UserId caller) {
    CardFilterSql sql = CardFilterSql.of(filter, caller.value(), clock.instant());
    Map<ListId, Long> out = new HashMap<>();
    jdbc.sql(
            "SELECT c.list_id, COUNT(*) AS n FROM card c WHERE c.list_id IN (:lists) AND "
                + OPEN_CARD
                + sql.where()
                + " GROUP BY c.list_id")
        .param("lists", lists.stream().map(ListId::value).toList())
        .params(sql.parameters())
        .query(rs -> {
          out.put(new ListId(rs.getInt("list_id")), rs.getLong("n"));
        });
    return out;
  }

  @Override
  public Map<ListId, List<CardId>> firstPages(
      List<ListId> lists, CardFilter filter, UserId caller, int limit) {
    CardFilterSql sql = CardFilterSql.of(filter, caller.value(), clock.instant());
    Map<ListId, List<CardId>> out = new LinkedHashMap<>();
    jdbc.sql(
            "SELECT t.id, t.list_id FROM (SELECT c.id, c.list_id, ROW_NUMBER() OVER"
                + " (PARTITION BY c.list_id ORDER BY c.position, c.id) AS rn FROM card c"
                + " WHERE c.list_id IN (:lists) AND "
                + OPEN_CARD
                + sql.where()
                + ") t WHERE t.rn <= :limit ORDER BY t.list_id, t.rn")
        .param("lists", lists.stream().map(ListId::value).toList())
        .params(sql.parameters())
        .param("limit", limit)
        .query(rs -> {
          out.computeIfAbsent(new ListId(rs.getInt("list_id")), k -> new ArrayList<>())
              .add(new CardId(rs.getInt("id")));
        });
    return out;
  }
}
