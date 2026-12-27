package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrelloImportWritePort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.PhpJsonEncoder;
import com.taskora.board.domain.model.TrelloImportCommand;
import com.taskora.board.domain.model.TrelloImportCommand.Activity;
import com.taskora.board.domain.model.TrelloImportCommand.Card;
import com.taskora.board.domain.model.TrelloImportCommand.ChecklistItem;
import com.taskora.board.domain.model.TrelloImportCommand.Comment;
import com.taskora.board.domain.model.TrelloImportCommand.File;
import com.taskora.board.domain.model.TrelloImportCommand.Label;
import com.taskora.board.domain.model.TrelloImportCommand.ListItem;
import com.taskora.board.domain.model.UserId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/**
 * Écritures de l'import (I-ADR-10) : valeurs de la commande écrites telles quelles (heures murales
 * sans conversion), seul « maintenant » passant par {@link LegacyClock}. Insertions groupées par
 * lots de {@value #BATCH_ROWS} lignes et {@value #BATCH_BYTES} octets de texte au plus.
 */
public class JdbcTrelloImportWrites implements TrelloImportWritePort {
  static final int BATCH_ROWS = 500;
  static final int BATCH_BYTES = 4 * 1024 * 1024;

  private final JdbcClient jdbc;
  private final JdbcTemplate template;
  private final LegacyClock clock;

  public JdbcTrelloImportWrites(JdbcClient jdbc, JdbcTemplate template, LegacyClock clock) {
    this.jdbc = jdbc;
    this.template = template;
    this.clock = clock;
  }

  @Override
  public Optional<CardText> lockCardText(int cardId, int maxBytes) {
    return jdbc.sql(
            "SELECT board_id, COALESCE(LENGTH(description), 0) AS size,"
                + " IF(LENGTH(description) <= ?, description, NULL) AS description"
                + " FROM card WHERE id = ? FOR UPDATE")
        .param(maxBytes)
        .param(cardId)
        .query((rs, n) ->
            new CardText(rs.getInt("board_id"), rs.getLong("size"), rs.getString("description")))
        .optional();
  }

  @Override
  public Optional<Receipt> reserveReceipt(String key, String sha256, Instant now) {
    try {
      jdbc.sql(
              "INSERT INTO board.import_receipt (idempotency_key, command_sha256, created_at)"
                  + " VALUES (?, ?, ?)")
          .param(key)
          .param(sha256)
          .param(LocalDateTime.ofInstant(now.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC))
          .update();
      return Optional.empty();
    } catch (DuplicateKeyException e) {
      return Optional.of(
          jdbc.sql(
                  "SELECT command_sha256, board_id, card_links FROM board.import_receipt"
                      + " WHERE idempotency_key = ?")
              .param(key)
              .query((rs, n) ->
                  new Receipt(
                      SqlRows.text(rs, "command_sha256"),
                      rs.getInt("board_id"),
                      rs.getInt("card_links")))
              .single());
    }
  }

  @Override
  public void completeReceipt(String key, BoardId board, int cardLinks) {
    jdbc.sql(
            "UPDATE board.import_receipt SET board_id = ?, card_links = ?"
                + " WHERE idempotency_key = ?")
        .param(board.value())
        .param(cardLinks)
        .param(key)
        .update();
  }

  @Override
  public boolean userExists(UserId user) {
    return jdbc.sql("SELECT COUNT(*) FROM `user` WHERE id = ?")
            .param(user.value())
            .query(Integer.class)
            .single()
        > 0;
  }

  @Override
  public Set<Integer> neighbours(UserId user) {
    return new HashSet<>(
        jdbc.sql(
                "SELECT DISTINCT theirs.user_id FROM board_member mine"
                    + " JOIN board_member theirs ON theirs.board_id = mine.board_id"
                    + " WHERE mine.user_id = ?")
            .param(user.value())
            .query((rs, n) -> rs.getInt(1))
            .list());
  }

  @Override
  public BoardId insertBoard(
      TrelloImportCommand.Board board, UserId owner, int cardSeq, Instant createdAt) {
    GeneratedKeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO board (title, description, background, created_at, owner_id, card_seq,"
                + " show_card_numbers) VALUES (?, ?, ?, ?, ?, ?, 1)")
        .param(board.title())
        .param(board.description())
        .param(board.background())
        .param(clock.toWall(createdAt))
        .param(owner.value())
        .param(cardSeq)
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant de tableau non renvoyé");
    }
    return new BoardId(key.intValue());
  }

  @Override
  public void insertMembers(
      BoardId board, UserId owner, List<Integer> memberIds, Instant joinedAt) {
    LocalDateTime at = clock.toWall(joinedAt);
    Batch batch =
        new Batch(
            "INSERT INTO board_member (role, favorite, joined_at, board_id, user_id)"
                + " VALUES (?, 0, ?, ?, ?)");
    batch.add("owner", at, board.value(), owner.value());
    for (int id : memberIds) {
      batch.add("member", at, board.value(), id);
    }
    batch.flush();
  }

  @Override
  public List<Integer> insertLabels(BoardId board, List<Label> labels) {
    Batch batch = new Batch("INSERT INTO label (name, color, board_id) VALUES (?, ?, ?)");
    for (Label label : labels) {
      batch.add(label.name(), label.color(), board.value());
    }
    batch.flush();
    return idsInInsertionOrder("SELECT id FROM label WHERE board_id = ? ORDER BY id", board);
  }

  @Override
  public List<Integer> insertLists(BoardId board, List<ListItem> lists) {
    Batch batch =
        new Batch(
            "INSERT INTO board_list (title, position, color, board_id, archived_at)"
                + " VALUES (?, ?, NULL, ?, ?)");
    for (ListItem list : lists) {
      batch.add(list.title(), list.position(), board.value(), list.archivedAt());
    }
    batch.flush();
    // Tableau invisible avant validation : l'ordre des identifiants est celui des insertions.
    return idsInInsertionOrder("SELECT id FROM board_list WHERE board_id = ? ORDER BY id", board);
  }

  private List<Integer> idsInInsertionOrder(String sql, BoardId board) {
    return jdbc.sql(sql).param(board.value()).query((rs, n) -> rs.getInt(1)).list();
  }

  @Override
  public List<Integer> insertCards(BoardId board, List<Card> cards, List<Integer> listIds) {
    Batch batch =
        new Batch(
            "INSERT INTO card (title, description, position, due_date, completed, cover,"
                + " priority, created_at, list_id, created_by_id, number, board_id, archived_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'none', ?, ?, NULL, ?, ?, ?)");
    for (Card card : cards) {
      batch.add(
          card.title(),
          card.description(),
          card.position(),
          card.dueDate(),
          card.completed() ? 1 : 0,
          card.cover(),
          card.createdAt(),
          listIds.get(card.list()),
          card.number(),
          board.value(),
          card.archivedAt());
    }
    batch.flush();
    Map<Integer, Integer> idByNumber = new HashMap<>();
    jdbc.sql("SELECT id, number FROM card WHERE board_id = ?")
        .param(board.value())
        .query(rs -> {
          idByNumber.put(rs.getInt("number"), rs.getInt("id"));
        });
    List<Integer> ids = new ArrayList<>(cards.size());
    for (Card card : cards) {
      Integer id = idByNumber.get(card.number());
      if (id == null) {
        throw new IllegalStateException("identifiant de carte non relu");
      }
      ids.add(id);
    }
    return ids;
  }

  @Override
  public void insertCardLabels(List<Card> cards, List<Integer> cardIds, List<Integer> labelIds) {
    Batch batch = new Batch("INSERT INTO card_label (card_id, label_id) VALUES (?, ?)");
    for (int i = 0; i < cards.size(); i++) {
      for (int label : cards.get(i).labels()) {
        batch.add(cardIds.get(i), labelIds.get(label));
      }
    }
    batch.flush();
  }

  @Override
  public void insertAssignees(List<Card> cards, List<Integer> cardIds) {
    Batch batch = new Batch("INSERT INTO card_assignee (card_id, user_id) VALUES (?, ?)");
    for (int i = 0; i < cards.size(); i++) {
      for (int user : cards.get(i).assigneeIds()) {
        batch.add(cardIds.get(i), user);
      }
    }
    batch.flush();
  }

  @Override
  public void insertChecklistItems(List<Card> cards, List<Integer> cardIds) {
    Batch batch =
        new Batch(
            "INSERT INTO checklist_item (content, done, position, card_id) VALUES (?, ?, ?, ?)");
    for (int i = 0; i < cards.size(); i++) {
      List<ChecklistItem> items = cards.get(i).checklist();
      for (int position = 0; position < items.size(); position++) {
        ChecklistItem item = items.get(position);
        batch.add(item.title(), item.done() ? 1 : 0, position, cardIds.get(i));
      }
    }
    batch.flush();
  }

  @Override
  public void insertComments(List<Comment> comments, List<Integer> cardIds) {
    Batch batch =
        new Batch(
            "INSERT INTO comment (content, created_at, card_id, author_id, external_author)"
                + " VALUES (?, ?, ?, ?, ?)");
    for (Comment c : comments) {
      batch.add(
          c.content(), c.createdAt(), cardIds.get(c.card()), c.authorId(), c.externalAuthor());
    }
    batch.flush();
  }

  @Override
  public void insertActivities(List<Activity> activities, List<Integer> cardIds) {
    Batch batch =
        new Batch(
            "INSERT INTO activity (type, data, created_at, card_id, actor_id, external_actor)"
                + " VALUES (?, ?, ?, ?, ?, ?)");
    for (Activity a : activities) {
      batch.add(
          a.type(),
          PhpJsonEncoder.encode(a.data()),
          a.createdAt(),
          cardIds.get(a.card()),
          a.userId(),
          a.externalActor());
    }
    batch.flush();
  }

  @Override
  public void insertFiles(BoardId board, List<File> files, List<Integer> cardIds) {
    Batch batch =
        new Batch(
            "INSERT INTO trello_import_file (trello_id, url, name, bytes, date, cover, status,"
                + " board_id, card_id, uploader_id) VALUES (?, ?, ?, ?, ?, ?, 'pending', ?, ?, ?)");
    for (File f : files) {
      batch.add(
          f.trelloId(),
          f.url(),
          f.name(),
          f.bytes(),
          f.date(),
          f.cover() ? 1 : 0,
          board.value(),
          cardIds.get(f.card()),
          f.uploaderId());
    }
    batch.flush();
  }

  @Override
  public void updateDescriptions(Map<Integer, String> descriptionByCardId) {
    Batch batch = new Batch("UPDATE card SET description = ? WHERE id = ?");
    descriptionByCardId.forEach((id, description) -> batch.add(description, id));
    batch.flush();
  }

  /** Lot d'une même instruction, envoyé dès qu'une des deux bornes serait dépassée. */
  private final class Batch {
    private final String sql;
    private final List<@Nullable Object[]> rows = new ArrayList<>();
    private long bytes;

    Batch(String sql) {
      this.sql = sql;
    }

    void add(@Nullable Object... row) {
      long size = 0;
      for (Object value : row) {
        if (value instanceof String text) {
          size += text.getBytes(StandardCharsets.UTF_8).length;
        }
      }
      if (rows.size() >= BATCH_ROWS || (!rows.isEmpty() && bytes + size > BATCH_BYTES)) {
        flush();
      }
      rows.add(row);
      bytes += size;
    }

    void flush() {
      if (!rows.isEmpty()) {
        template.batchUpdate(sql, rows);
        rows.clear();
        bytes = 0;
      }
    }
  }
}
