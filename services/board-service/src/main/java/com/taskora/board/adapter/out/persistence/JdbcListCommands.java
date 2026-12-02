package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.in.ListView;
import com.taskora.board.application.port.out.ListCommandPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Écritures sur {@code board_list} et verrous (DML seulement, B-ADR-1) : un {@code UPDATE} ne
 * touche que les colonnes modifiées, les dates sont celles de {@link LegacyClock}, les valeurs sont
 * toujours liées.
 */
public class JdbcListCommands implements ListCommandPort {
  private static final String LOCK_PREFIX =
      "SELECT id, board_id, title, position, deleted_at IS NOT NULL AS trashed,"
          + " archived_at IS NOT NULL AS archived FROM board_list WHERE id IN (";

  private static final String LOCK_SUFFIX = ") ORDER BY id FOR UPDATE";

  private static final String LOCK_ALL =
      "SELECT id, board_id, title, position, deleted_at IS NOT NULL AS trashed,"
          + " archived_at IS NOT NULL AS archived FROM board_list WHERE board_id = ?"
          + " ORDER BY id FOR UPDATE";

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcListCommands(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public void lockBoard(BoardId board) {
    jdbc.sql("SELECT id FROM board WHERE id = ? FOR UPDATE")
        .param(board.value())
        .query((rs, n) -> rs.getInt("id"))
        .list();
  }

  @Override
  public List<LockedList> lock(List<ListId> lists) {
    // Fragments constants : seul le nombre de marqueurs « ? » varie, jamais une valeur.
    StringJoiner markers = new StringJoiner(", ");
    lists.forEach(list -> markers.add("?"));
    return jdbc.sql(LOCK_PREFIX + markers + LOCK_SUFFIX)
        .params(lists.stream().map(ListId::value).toList())
        .query((rs, n) -> locked(rs))
        .list();
  }

  private static LockedList locked(ResultSet rs) throws SQLException {
    return new LockedList(
        new ListId(rs.getInt("id")),
        new BoardId(rs.getInt("board_id")),
        SqlRows.text(rs, "title"),
        rs.getInt("position"),
        rs.getBoolean("trashed"),
        rs.getBoolean("archived"));
  }

  @Override
  public List<LockedList> lockAll(BoardId board) {
    // Index de board_id : les lignes sont parcourues, donc verrouillées, par identifiants
    // croissants.
    return jdbc.sql(LOCK_ALL).param(board.value()).query((rs, n) -> locked(rs)).list();
  }

  @Override
  public ListId insert(BoardId board, String title, int position) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql("INSERT INTO board_list (title, position, color, board_id) VALUES (?, ?, NULL, ?)")
        .param(title)
        .param(position)
        .param(board.value())
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant de liste non renvoyé");
    }
    return new ListId(key.intValue());
  }

  @Override
  public void setPosition(ListId list, int position) {
    jdbc.sql("UPDATE board_list SET position = ? WHERE id = ?")
        .param(position)
        .param(list.value())
        .update();
  }

  @Override
  public void update(
      ListId list, @Nullable String title, boolean colorChanged, @Nullable String color) {
    // Colonnes choisies parmi des fragments constants ; toutes les valeurs sont liées.
    StringJoiner set = new StringJoiner(", ", "UPDATE board_list SET ", " WHERE id = :id");
    if (title != null) {
      set.add("title = :title");
    }
    if (colorChanged) {
      set.add("color = :color");
    }
    JdbcClient.StatementSpec spec = jdbc.sql(set.toString()).param("id", list.value());
    if (title != null) {
      spec = spec.param("title", title);
    }
    if (colorChanged) {
      spec = spec.param("color", color);
    }
    spec.update();
  }

  @Override
  public void markTrashed(ListId list, UserId by, Instant at) {
    jdbc.sql("UPDATE board_list SET deleted_at = ?, deleted_by_id = ? WHERE id = ?")
        .param(clock.toWall(at))
        .param(by.value())
        .param(list.value())
        .update();
  }

  @Override
  public void markArchived(ListId list, Instant at) {
    jdbc.sql("UPDATE board_list SET archived_at = ? WHERE id = ?")
        .param(clock.toWall(at))
        .param(list.value())
        .update();
  }

  @Override
  public void restoreArchived(ListId list, int position) {
    jdbc.sql("UPDATE board_list SET archived_at = NULL, position = ? WHERE id = ?")
        .param(position)
        .param(list.value())
        .update();
  }

  @Override
  public void restoreTrashed(ListId list, @Nullable Integer position) {
    if (position == null) {
      jdbc.sql("UPDATE board_list SET deleted_at = NULL, deleted_by_id = NULL WHERE id = ?")
          .param(list.value())
          .update();
      return;
    }
    jdbc.sql(
            "UPDATE board_list SET deleted_at = NULL, deleted_by_id = NULL, position = ?"
                + " WHERE id = ?")
        .param(position)
        .param(list.value())
        .update();
  }

  @Override
  public Optional<ListView> view(ListId list) {
    return jdbc.sql(
            "SELECT l.id, l.title, l.position, l.color, l.archived_at,"
                + " (SELECT COUNT(*) FROM card c WHERE c.list_id = l.id"
                + " AND c.archived_at IS NULL AND c.deleted_at IS NULL) AS card_count"
                + " FROM board_list l WHERE l.id = ?")
        .param(list.value())
        .query((rs, n) -> listView(rs))
        .optional();
  }

  private ListView listView(ResultSet rs) throws SQLException {
    LocalDateTime archivedAt = rs.getObject("archived_at", LocalDateTime.class);
    return new ListView(
        rs.getInt("id"),
        SqlRows.text(rs, "title"),
        rs.getInt("position"),
        rs.getString("color"),
        archivedAt == null ? null : clock.fromWall(archivedAt),
        rs.getInt("card_count"));
  }
}
