package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Ordres JDBC de la purge, exécutés <b>dans</b> la transaction (B-ADR-17 point 3) : verrous dans
 * l'ordre global de B-ADR-4 (tableau, liste, carte), relecture de {@code deleted_at} sous verrou,
 * lecture des clés de stockage, couvertures détachées, suppression ; les cascades sont celles
 * d'InnoDB (clés étrangères {@code ON DELETE CASCADE}, aucun droit sur les tables filles, FA10).
 * Toutes les valeurs sont liées ; les fragments de SQL sont des constantes.
 */
public class JdbcTrashPurgeCommands implements TrashPurgeCommandPort {
  private static final String LOCK_BOARD =
      "SELECT id, deleted_at FROM board WHERE id = ? FOR UPDATE";
  private static final String LOCK_LIST =
      "SELECT id, board_id, deleted_at FROM board_list WHERE id = ? FOR UPDATE";
  private static final String LOCK_CARD =
      "SELECT id, board_id, list_id, deleted_at FROM card WHERE id = ? FOR UPDATE";

  private static final String LIST_BOARD = "SELECT board_id FROM board_list WHERE id = ?";
  private static final String CARD_PLACE = "SELECT board_id, list_id FROM card WHERE id = ?";

  private static final String KEYS_PREFIX =
      "SELECT a.id, a.storage_key, a.thumb_key, a.preview_key FROM attachment a";
  private static final String KEYS_SUFFIX = " ORDER BY a.id";

  /**
   * Seuls les textes qui contiennent un identifiant d'objet (32 chiffres hexadécimaux) sont lus :
   * les autres ne citent aucun fichier.
   */
  private static final String CITES = " REGEXP '[0-9a-f]{32}'";

  private static final String DESCRIPTIONS = "SELECT c.description AS txt FROM card c WHERE ";
  private static final String COMMENTS =
      "SELECT m.content AS txt FROM comment m JOIN card c ON c.id = m.card_id WHERE ";

  /** Ligne d'un élément verrouillé : tableau, éventuelle liste de la carte, état de corbeille. */
  private record Row(int id, int boardId, @Nullable LocalDateTime deletedAt) {}

  private final JdbcClient jdbc;

  /**
   * Crée les ordres.
   *
   * @param jdbc accès JDBC
   */
  public JdbcTrashPurgeCommands(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<LockedItem> lock(
      PurgeTarget target, int id, PurgeMode mode, LocalDateTime bound) {
    return switch (target) {
      case BOARD -> lockBoard(id, mode, bound);
      case LIST -> lockList(id, mode, bound);
      case CARD -> lockCard(id, mode, bound);
    };
  }

  private Optional<LockedItem> lockBoard(int id, PurgeMode mode, LocalDateTime bound) {
    Optional<Row> board = lockBoardRow(id);
    if (board.isEmpty() || !mode.purgeable(board.get().deletedAt(), bound)) {
      return Optional.empty();
    }
    return Optional.of(new LockedItem(PurgeTarget.BOARD, id, id, true));
  }

  private Optional<LockedItem> lockList(int id, PurgeMode mode, LocalDateTime bound) {
    Optional<Integer> boardId = jdbc.sql(LIST_BOARD).param(id).query(Integer.class).optional();
    if (boardId.isEmpty()) {
      return Optional.empty();
    }
    Optional<Row> board = lockBoardRow(boardId.get());
    if (board.isEmpty()) {
      return Optional.empty();
    }
    Optional<Row> list =
        jdbc.sql(LOCK_LIST)
            .param(id)
            .query((rs, n) ->
                new Row(
                    rs.getInt("id"),
                    rs.getInt("board_id"),
                    rs.getObject("deleted_at", LocalDateTime.class)))
            .optional();
    // La liste a changé de tableau entre la lecture et le verrou : impossible pour une liste (T5),
    // traité comme disparu.
    if (list.isEmpty()
        || list.get().boardId() != boardId.get()
        || !mode.purgeable(list.get().deletedAt(), bound)) {
      return Optional.empty();
    }
    return Optional.of(
        new LockedItem(PurgeTarget.LIST, id, boardId.get(), board.get().deletedAt() != null));
  }

  private Optional<LockedItem> lockCard(int id, PurgeMode mode, LocalDateTime bound) {
    Optional<int[]> place =
        jdbc.sql(CARD_PLACE)
            .param(id)
            .query((rs, n) -> new int[] {rs.getInt("board_id"), rs.getInt("list_id")})
            .optional();
    if (place.isEmpty()) {
      return Optional.empty();
    }
    int boardId = place.get()[0];
    int listId = place.get()[1];
    Optional<Row> board = lockBoardRow(boardId);
    if (board.isEmpty()) {
      return Optional.empty();
    }
    jdbc.sql("SELECT id FROM board_list WHERE id = ? FOR UPDATE")
        .param(listId)
        .query(Integer.class)
        .list();
    Optional<Row> card =
        jdbc.sql(LOCK_CARD)
            .param(id)
            .query((rs, n) ->
                new Row(
                    rs.getInt("id"),
                    rs.getInt("board_id"),
                    rs.getObject("deleted_at", LocalDateTime.class)))
            .optional();
    if (card.isEmpty()
        || card.get().boardId() != boardId
        || !mode.purgeable(card.get().deletedAt(), bound)) {
      return Optional.empty();
    }
    return Optional.of(
        new LockedItem(PurgeTarget.CARD, id, boardId, board.get().deletedAt() != null));
  }

  private Optional<Row> lockBoardRow(int boardId) {
    return jdbc.sql(LOCK_BOARD)
        .param(boardId)
        .query((rs, n) ->
            new Row(
                rs.getInt("id"), rs.getInt("id"), rs.getObject("deleted_at", LocalDateTime.class)))
        .optional();
  }

  @Override
  public List<AttachmentFileKeys> readKeys(LockedItem item) {
    String sql =
        switch (item.target()) {
          case CARD -> KEYS_PREFIX + " WHERE a.card_id = ?" + KEYS_SUFFIX;
          case LIST ->
              KEYS_PREFIX + " JOIN card c ON c.id = a.card_id WHERE c.list_id = ?" + KEYS_SUFFIX;
          case BOARD ->
              KEYS_PREFIX + " JOIN card c ON c.id = a.card_id WHERE c.board_id = ?" + KEYS_SUFFIX;
        };
    return jdbc.sql(sql)
        .param(item.id())
        .query((rs, n) ->
            new AttachmentFileKeys(
                rs.getLong("id"),
                rs.getString("storage_key"),
                rs.getString("thumb_key"),
                rs.getString("preview_key")))
        .list();
  }

  @Override
  public List<String> readTexts(LockedItem item) {
    String cards =
        switch (item.target()) {
          case CARD -> "c.id = ?";
          case LIST -> "c.list_id = ?";
          case BOARD -> "c.board_id = ?";
        };
    List<String> texts = new ArrayList<>();
    if (item.target() == PurgeTarget.BOARD) {
      texts.addAll(
          texts(
              "SELECT description AS txt FROM board WHERE id = ? AND description" + CITES,
              item.id()));
    }
    texts.addAll(
        texts(DESCRIPTIONS + cards + " AND c.description" + CITES + " ORDER BY c.id", item.id()));
    texts.addAll(texts(COMMENTS + cards + " AND m.content" + CITES + " ORDER BY m.id", item.id()));
    return texts;
  }

  private List<String> texts(String sql, int id) {
    return jdbc.sql(sql).param(id).query((rs, n) -> SqlRows.text(rs, "txt")).list();
  }

  @Override
  public Removed delete(LockedItem item) {
    return switch (item.target()) {
      case CARD -> {
        detachCovers(PurgeTarget.CARD, item.id());
        deleteRow(PurgeTarget.CARD, item.id());
        yield new Removed(0, 0);
      }
      case LIST -> {
        int cards = count("SELECT COUNT(*) FROM card WHERE list_id = ?", item.id());
        detachCovers(PurgeTarget.LIST, item.id());
        deleteRow(PurgeTarget.LIST, item.id());
        yield new Removed(0, cards);
      }
      case BOARD -> {
        int lists = count("SELECT COUNT(*) FROM board_list WHERE board_id = ?", item.id());
        int cards = count("SELECT COUNT(*) FROM card WHERE board_id = ?", item.id());
        detachCovers(PurgeTarget.BOARD, item.id());
        deleteRow(PurgeTarget.BOARD, item.id());
        yield new Removed(lists, cards);
      }
    };
  }

  private int count(String sql, int id) {
    return jdbc.sql(sql).param(id).query(Integer.class).single();
  }

  /** Casse le cycle carte ↔ couverture avant la cascade (comme Symfony) ; requêtes littérales. */
  private void detachCovers(PurgeTarget target, int id) {
    String sql =
        switch (target) {
          case CARD ->
              "UPDATE card SET cover_attachment_id = NULL "
                  + "WHERE id = ? AND cover_attachment_id IS NOT NULL";
          case LIST ->
              "UPDATE card SET cover_attachment_id = NULL "
                  + "WHERE list_id = ? AND cover_attachment_id IS NOT NULL";
          case BOARD ->
              "UPDATE card SET cover_attachment_id = NULL "
                  + "WHERE board_id = ? AND cover_attachment_id IS NOT NULL";
        };
    jdbc.sql(sql).param(id).update();
  }

  private void deleteRow(PurgeTarget target, int id) {
    String sql =
        switch (target) {
          case CARD -> "DELETE FROM card WHERE id = ?";
          case LIST -> "DELETE FROM board_list WHERE id = ?";
          case BOARD -> "DELETE FROM board WHERE id = ?";
        };
    int deleted = jdbc.sql(sql).param(id).update();
    if (deleted != 1) {
      throw new IllegalStateException("suppression incohérente sous verrou : " + target);
    }
  }
}
