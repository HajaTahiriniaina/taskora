package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CardEditorPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardActivityDiff.CoverImage;
import com.taskora.board.domain.model.CardActivityDiff.LabelSnapshot;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Écritures des cartes par {@code PATCH} et par assignation (JDBC, B-ADR-1) : {@code UPDATE}
 * partiel (seules les colonnes modifiées), {@code due_date} en heure murale UTC (E31), lectures de
 * décision verrouillantes (B-ADR-4). Le texte SQL est constant ; seules des valeurs sont liées.
 */
public class JdbcCardEditor implements CardEditorPort {
  private final JdbcClient jdbc;

  public JdbcCardEditor(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<CardState> lock(CardId card) {
    Optional<Locked> locked =
        jdbc.sql(
                "SELECT id, board_id, title, description, due_date, completed, cover, priority,"
                    + " cover_attachment_id FROM card WHERE id = ? FOR UPDATE")
            .param(card.value())
            .query((rs, n) -> locked(rs))
            .optional();
    if (locked.isEmpty()) {
      return Optional.empty();
    }
    Locked row = locked.get();
    Integer attachmentId = row.coverAttachmentId();
    CoverImage cover = attachmentId == null ? null : coverImage(attachmentId);
    return Optional.of(
        new CardState(
            card,
            row.board(),
            row.title(),
            row.description(),
            row.dueDate(),
            row.completed(),
            row.cover(),
            row.priority(),
            cover));
  }

  /** Nom de la pièce jointe de couverture (lecture simple : le compte n'a que {@code SELECT}). */
  private @Nullable CoverImage coverImage(int attachmentId) {
    return jdbc.sql("SELECT name FROM attachment WHERE id = ?")
        .param(attachmentId)
        .query((rs, n) -> SqlRows.text(rs, "name"))
        .optional()
        .map(name -> new CoverImage(attachmentId, name))
        .orElse(null);
  }

  private record Locked(
      BoardId board,
      String title,
      @Nullable String description,
      @Nullable Instant dueDate,
      boolean completed,
      @Nullable String cover,
      String priority,
      @Nullable Integer coverAttachmentId) {}

  private static Locked locked(ResultSet rs) throws SQLException {
    LocalDateTime due = rs.getObject("due_date", LocalDateTime.class);
    int attachment = rs.getInt("cover_attachment_id");
    return new Locked(
        new BoardId(rs.getInt("board_id")),
        SqlRows.text(rs, "title"),
        rs.getString("description"),
        due == null ? null : LegacyClock.fromUtcWall(due).toInstant(),
        rs.getBoolean("completed"),
        rs.getString("cover"),
        SqlRows.text(rs, "priority"),
        rs.wasNull() ? null : attachment);
  }

  @Override
  public List<LabelSnapshot> labelsOf(CardId card) {
    List<Integer> ids =
        jdbc.sql("SELECT label_id FROM card_label WHERE card_id = ? ORDER BY label_id FOR UPDATE")
            .param(card.value())
            .query((rs, n) -> rs.getInt("label_id"))
            .list();
    if (ids.isEmpty()) {
      return List.of();
    }
    return jdbc.sql("SELECT id, name, color FROM label WHERE id IN (:ids) ORDER BY id")
        .param("ids", ids)
        .query((rs, n) -> label(rs))
        .list();
  }

  @Override
  public Optional<AttachmentRef> attachment(long id) {
    return jdbc.sql("SELECT id, card_id, name, storage_key FROM attachment WHERE id = ?")
        .param(id)
        .query((rs, n) ->
            new AttachmentRef(
                rs.getInt("id"),
                new CardId(rs.getInt("card_id")),
                SqlRows.text(rs, "name"),
                SqlRows.text(rs, "storage_key")))
        .optional();
  }

  @Override
  public List<LabelSnapshot> labelsOfBoard(BoardId board, List<Long> ids) {
    Map<Long, LabelSnapshot> found = new HashMap<>();
    // LOCK IN SHARE MODE (B-ADR-15 point 4) : sérialise contre la suppression de l'étiquette.
    jdbc.sql(
            "SELECT id, name, color FROM label WHERE board_id = :board AND id IN (:ids)"
                + " ORDER BY id LOCK IN SHARE MODE")
        .param("board", board.value())
        .param("ids", ids)
        .query((rs, n) -> label(rs))
        .list()
        .forEach(label -> found.put((long) label.id(), label));
    // Ordre de la requête, sans doublon : c'est l'ordre des entrées « label_added ».
    Map<Long, LabelSnapshot> ordered = new LinkedHashMap<>();
    for (Long id : ids) {
      LabelSnapshot label = found.get(id);
      if (label != null) {
        ordered.putIfAbsent(id, label);
      }
    }
    return new ArrayList<>(ordered.values());
  }

  private static LabelSnapshot label(ResultSet rs) throws SQLException {
    return new LabelSnapshot(rs.getInt("id"), SqlRows.text(rs, "name"), SqlRows.text(rs, "color"));
  }

  @Override
  public void update(CardId card, Map<CardColumn, @Nullable Object> changes) {
    List<String> assignments = new ArrayList<>();
    List<@Nullable Object> values = new ArrayList<>();
    for (Map.Entry<CardColumn, @Nullable Object> change : changes.entrySet()) {
      assignments.add(column(change.getKey()) + " = ?");
      values.add(value(change.getKey(), change.getValue()));
    }
    values.add(card.value());
    JdbcClient.StatementSpec statement =
        jdbc.sql("UPDATE card SET " + String.join(", ", assignments) + " WHERE id = ?");
    for (@Nullable Object value : values) {
      statement = statement.param(value);
    }
    statement.update();
  }

  /** Nom SQL d'une colonne : constantes, jamais une valeur d'entrée. */
  private static String column(CardColumn column) {
    return switch (column) {
      case TITLE -> "title";
      case DESCRIPTION -> "description";
      case DUE_DATE -> "due_date";
      case COMPLETED -> "completed";
      case COVER -> "cover";
      case COVER_ATTACHMENT_ID -> "cover_attachment_id";
      case PRIORITY -> "priority";
    };
  }

  private static @Nullable Object value(CardColumn column, @Nullable Object value) {
    if (column == CardColumn.DUE_DATE) {
      return value == null ? null : LegacyClock.toUtcWall((Instant) value);
    }
    return value;
  }

  @Override
  public void changeLabels(CardId card, List<Integer> removed, List<Integer> added) {
    if (!removed.isEmpty()) {
      jdbc.sql("DELETE FROM card_label WHERE card_id = :card AND label_id IN (:ids)")
          .param("card", card.value())
          .param("ids", removed)
          .update();
    }
    for (int label : added) {
      jdbc.sql("INSERT INTO card_label (card_id, label_id) VALUES (?, ?)")
          .param(card.value())
          .param(label)
          .update();
    }
  }

  @Override
  public List<UserId> assigneesOf(CardId card) {
    return jdbc.sql("SELECT user_id FROM card_assignee WHERE card_id = ? ORDER BY user_id")
        .param(card.value())
        .query((rs, n) -> new UserId(rs.getInt("user_id")))
        .list();
  }

  @Override
  public boolean lockMembership(BoardId board, long user) {
    return !jdbc.sql(
            "SELECT id FROM board_member WHERE board_id = ? AND user_id = ? LOCK IN SHARE MODE")
        .param(board.value())
        .param(user)
        .query((rs, n) -> rs.getInt("id"))
        .list()
        .isEmpty();
  }

  @Override
  public boolean isAssigned(CardId card, UserId user) {
    return !jdbc.sql(
            "SELECT user_id FROM card_assignee WHERE card_id = ? AND user_id = ? FOR UPDATE")
        .param(card.value())
        .param(user.value())
        .query((rs, n) -> rs.getInt("user_id"))
        .list()
        .isEmpty();
  }

  @Override
  public void assign(CardId card, UserId user) {
    jdbc.sql("INSERT INTO card_assignee (card_id, user_id) VALUES (?, ?)")
        .param(card.value())
        .param(user.value())
        .update();
  }

  @Override
  public void unassign(CardId card, UserId user) {
    jdbc.sql("DELETE FROM card_assignee WHERE card_id = ? AND user_id = ?")
        .param(card.value())
        .param(user.value())
        .update();
  }
}
