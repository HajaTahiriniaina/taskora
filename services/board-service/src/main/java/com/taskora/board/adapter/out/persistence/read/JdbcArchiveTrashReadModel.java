package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.SqlRows;
import com.taskora.board.application.port.in.BoardTrashView;
import com.taskora.board.application.port.in.DeletionView;
import com.taskora.board.application.port.in.ListView;
import com.taskora.board.application.port.in.TrashedCardView;
import com.taskora.board.application.port.in.TrashedListView;
import com.taskora.board.application.port.out.ArchiveTrashReadPort;
import com.taskora.board.domain.model.ArchiveSearch;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Archives et corbeille (B-ADR-8) : nombre de requêtes constant (compteurs en sous-requêtes
 * corrélées, jamais une requête par liste). Ordres du contrat (R8) ; dates de Paris par {@link
 * LegacyClock}, {@code purgeAt} = {@code deleted_at} + 30 jours calendaires (B-ADR-11 §3).
 */
public class JdbcArchiveTrashReadModel implements ArchiveTrashReadPort {
  private static final String OPEN_CARD_OF_LIST =
      "(SELECT COUNT(*) FROM card c WHERE c.list_id = l.id"
          + " AND c.archived_at IS NULL AND c.deleted_at IS NULL)";

  /** Cartes de la liste hors corbeille, archivées comprises. */
  private static final String UNTRASHED_CARD_OF_LIST =
      "(SELECT COUNT(*) FROM card c WHERE c.list_id = l.id AND c.deleted_at IS NULL)";

  private static final String ARCHIVED_FROM =
      " FROM card c JOIN board_list l ON l.id = c.list_id WHERE c.board_id = :board"
          + " AND c.archived_at IS NOT NULL AND c.deleted_at IS NULL AND l.deleted_at IS NULL";

  private static final String ARCHIVED_MATCH = " AND (c.title LIKE :q OR c.description LIKE :q";

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcArchiveTrashReadModel(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public ArchivedPage archivedCards(BoardId board, ArchiveSearch search, long offset, int limit) {
    String match = "";
    OptionalLong number = OptionalLong.empty();
    if (search.active()) {
      number = search.number();
      match = ARCHIVED_MATCH + (number.isPresent() ? " OR c.number = :n)" : ")");
    }
    String from = ARCHIVED_FROM + match;
    var count = jdbc.sql("SELECT COUNT(*)" + from).param("board", board.value());
    var page =
        jdbc.sql(
                "SELECT c.id, l.title AS list_title"
                    + from
                    + " ORDER BY c.archived_at DESC, c.id DESC LIMIT :limit OFFSET :offset")
            .param("board", board.value())
            .param("limit", limit)
            .param("offset", offset);
    if (search.active()) {
      count = count.param("q", search.likePattern());
      page = page.param("q", search.likePattern());
    }
    if (number.isPresent()) {
      count = count.param("n", number.getAsLong());
      page = page.param("n", number.getAsLong());
    }
    long total = count.query(Long.class).single();
    List<ArchivedRef> refs =
        page.query((rs, n) ->
                new ArchivedRef(new CardId(rs.getInt("id")), SqlRows.text(rs, "list_title")))
            .list();
    return new ArchivedPage(total, refs);
  }

  @Override
  public List<ListView> archivedLists(BoardId board) {
    return jdbc.sql(
            "SELECT l.id, l.title, l.position, l.color, l.archived_at, "
                + OPEN_CARD_OF_LIST
                + " AS card_count FROM board_list l WHERE l.board_id = :board"
                + " AND l.archived_at IS NOT NULL AND l.deleted_at IS NULL"
                + " ORDER BY l.archived_at DESC, l.position, l.id")
        .param("board", board.value())
        .query((rs, n) -> list(rs))
        .list();
  }

  @Override
  public BoardTrashView trash(BoardId board, int cardLimit) {
    List<TrashedListView> lists =
        jdbc.sql(
                "SELECT l.id, l.title, l.position, l.color, l.archived_at, l.deleted_at,"
                    + " u.name AS deleted_by, "
                    + UNTRASHED_CARD_OF_LIST
                    + " AS card_count FROM board_list l"
                    + " LEFT JOIN `user` u ON u.id = l.deleted_by_id"
                    + " WHERE l.board_id = :board AND l.deleted_at IS NOT NULL"
                    + " ORDER BY l.deleted_at DESC, l.id")
            .param("board", board.value())
            .query((rs, n) -> new TrashedListView(list(rs), deletion(rs)))
            .list();
    List<TrashedCardView> cards =
        jdbc.sql(
                "SELECT c.id, c.number, c.title, c.list_id, l.title AS list_title,"
                    + " l.deleted_at AS list_deleted_at, c.archived_at, c.deleted_at,"
                    + " u.name AS deleted_by FROM card c JOIN board_list l ON l.id = c.list_id"
                    + " LEFT JOIN `user` u ON u.id = c.deleted_by_id"
                    + " WHERE c.board_id = :board AND c.deleted_at IS NOT NULL"
                    + " ORDER BY c.deleted_at DESC, c.id LIMIT :limit")
            .param("board", board.value())
            .param("limit", cardLimit)
            .query((rs, n) ->
                new TrashedCardView(
                    rs.getInt("id"),
                    rs.getInt("number"),
                    SqlRows.text(rs, "title"),
                    rs.getInt("list_id"),
                    SqlRows.text(rs, "list_title"),
                    rs.getObject("list_deleted_at", LocalDateTime.class) != null,
                    rs.getObject("archived_at", LocalDateTime.class) != null,
                    deletion(rs)))
            .list();
    return new BoardTrashView(lists, cards);
  }

  private ListView list(ResultSet rs) throws SQLException {
    LocalDateTime archived = rs.getObject("archived_at", LocalDateTime.class);
    return new ListView(
        rs.getInt("id"),
        SqlRows.text(rs, "title"),
        rs.getInt("position"),
        rs.getString("color"),
        archived == null ? null : clock.fromWall(archived),
        rs.getInt("card_count"));
  }

  private DeletionView deletion(ResultSet rs) throws SQLException {
    LocalDateTime deletedAt = SqlRows.wall(rs, "deleted_at");
    return new DeletionView(
        clock.fromWall(deletedAt), rs.getString("deleted_by"), clock.purgeAt(deletedAt));
  }
}
