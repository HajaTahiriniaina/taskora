package com.taskora.imports.contract;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Les lignes d'un tableau importé (toutes les tables d'IF2), normalisées comme le miroir de
 * SC-IMPORT-019 : identifiants remplacés par le rang ou le numéro de carte, importateur et dates «
 * maintenant » de l'import.
 */
final class ImportSnapshot {
  private static final tools.jackson.databind.json.JsonMapper JSON = Golden.JSON;
  private static final Pattern LINK = Pattern.compile("/boards/([0-9]+)\\?card=([0-9]+)");
  private static final Pattern WALL =
      Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}");
  private static final Pattern ATOM =
      Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}[+-][0-9]{2}:[0-9]{2}");
  private static final DateTimeFormatter WALL_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  /** Intervalle de l'import, élargi de 5 s : une date qui y tombe est un « maintenant ». */
  record Window(Instant from, Instant to) {
    static Window around(Instant before, Instant after) {
      return new Window(before.minusSeconds(5), after.plusSeconds(5));
    }

    boolean holds(Instant instant) {
      return !instant.isBefore(from) && !instant.isAfter(to);
    }
  }

  /** Jetons des identifiants d'un tableau, par nature. */
  private static final class Ids {
    private final Map<String, Map<Long, String>> byKind = new HashMap<>();
    private final Window window;
    private final long boardId;

    Ids(long boardId, Window window) {
      this.boardId = boardId;
      this.window = window;
    }

    void put(String kind, long id, String token) {
      byKind.computeIfAbsent(kind, k -> new HashMap<>()).put(id, token);
    }

    /** Un identifiant inconnu reste visible, précédé de « ? » : la comparaison échoue. */
    String token(String kind, long id) {
      String found = byKind.getOrDefault(kind, Map.of()).get(id);
      if (found != null) {
        return found;
      }
      return "user".equals(kind) ? "user:" + id : "?" + kind + ":" + id;
    }

    String text(String value) {
      if (WALL.matcher(value).matches()) {
        Instant instant =
            LocalDateTime.parse(value, WALL_FORMAT).atZone(ZoneId.of("Europe/Paris")).toInstant();
        return window.holds(instant) ? "<now>" : value;
      }
      if (ATOM.matcher(value).matches()) {
        return window.holds(OffsetDateTime.parse(value).toInstant()) ? "<now>" : value;
      }
      Matcher m = LINK.matcher(value);
      StringBuilder out = new StringBuilder();
      while (m.find()) {
        long board = Long.parseLong(m.group(1));
        String replaced =
            "/boards/"
                + (board == boardId ? "B" : "?" + board)
                + "?card="
                + token("card", Long.parseLong(m.group(2)));
        m.appendReplacement(out, Matcher.quoteReplacement(replaced));
      }
      m.appendTail(out);
      return out.toString();
    }
  }

  private static final String OF_CARD = " t JOIN card c ON c.id = t.card_id WHERE c.board_id = ?";

  /** Relit le tableau {@code boardId} importé par {@code importer} pendant {@code window}. */
  static JsonNode read(Connection db, long boardId, long importer, Window window)
      throws SQLException {
    Ids ids = new Ids(boardId, window);
    ids.put("board", boardId, "B");
    ids.put("user", importer, "owner");

    Map<String, List<Map<String, String>>> raw = new LinkedHashMap<>();
    raw.put("board", q(db, "SELECT * FROM board WHERE id = ?", boardId));
    raw.put(
        "board_member",
        q(db, "SELECT * FROM board_member WHERE board_id = ? ORDER BY id", boardId));
    raw.put("label", q(db, "SELECT * FROM label WHERE board_id = ? ORDER BY id", boardId));
    raw.put(
        "board_list", q(db, "SELECT * FROM board_list WHERE board_id = ? ORDER BY id", boardId));
    raw.put("card", q(db, "SELECT * FROM card WHERE board_id = ? ORDER BY number", boardId));
    raw.put(
        "card_label",
        q(db, "SELECT t.* FROM card_label" + OF_CARD + " ORDER BY c.number, t.label_id", boardId));
    raw.put(
        "card_assignee",
        q(
            db,
            "SELECT t.* FROM card_assignee" + OF_CARD + " ORDER BY c.number, t.user_id",
            boardId));
    raw.put(
        "checklist_item",
        q(
            db,
            "SELECT t.* FROM checklist_item" + OF_CARD + " ORDER BY c.number, t.position, t.id",
            boardId));
    raw.put(
        "comment",
        q(db, "SELECT t.* FROM comment" + OF_CARD + " ORDER BY c.number, t.id", boardId));
    raw.put(
        "activity",
        q(db, "SELECT t.* FROM activity" + OF_CARD + " ORDER BY c.number, t.id", boardId));
    raw.put(
        "trello_import_file",
        q(
            db,
            "SELECT t.* FROM trello_import_file t JOIN card c ON c.id = t.card_id"
                + " WHERE t.board_id = ? ORDER BY c.number, t.id",
            boardId));
    raw.put(
        "attachment", q(db, "SELECT t.* FROM attachment" + OF_CARD + " ORDER BY t.id", boardId));
    for (String table : List.of("custom_field", "invitation", "notification")) {
      raw.put(table, q(db, "SELECT * FROM " + table + " WHERE board_id = ? ORDER BY id", boardId));
    }

    index(ids, "label", raw.get("label"), "E");
    index(ids, "list", raw.get("board_list"), "L");
    index(ids, "comment", raw.get("comment"), "M");
    index(ids, "checklist", raw.get("checklist_item"), "K");
    index(ids, "activity", raw.get("activity"), "A");
    index(ids, "file", raw.get("trello_import_file"), "F");
    for (Map<String, String> card : raw.get("card")) {
      ids.put("card", Long.parseLong(card.get("id")), "C" + card.get("number"));
    }

    return tables(ids, raw);
  }

  private static List<Map<String, String>> q(Connection db, String sql, long boardId)
      throws SQLException {
    try (PreparedStatement p = db.prepareStatement(sql)) {
      p.setLong(1, boardId);
      try (ResultSet rs = p.executeQuery()) {
        List<Map<String, String>> out = new ArrayList<>();
        while (rs.next()) {
          Map<String, String> row = new LinkedHashMap<>();
          for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
            row.put(rs.getMetaData().getColumnLabel(i), rs.getString(i));
          }
          out.add(row);
        }
        return out;
      }
    }
  }

  private static void index(Ids ids, String kind, List<Map<String, String>> rows, String prefix) {
    for (int i = 0; i < rows.size(); i++) {
      ids.put(kind, Long.parseLong(rows.get(i).get("id")), prefix + i);
    }
  }

  private static JsonNode tables(Ids ids, Map<String, List<Map<String, String>>> raw) {
    Map<String, String> references =
        Map.of(
            "board_id", "board",
            "list_id", "list",
            "card_id", "card",
            "label_id", "label",
            "user_id", "user",
            "owner_id", "user",
            "author_id", "user",
            "actor_id", "user",
            "uploader_id", "user",
            "created_by_id", "user");
    ObjectNode out = JSON.createObjectNode();
    raw.forEach((table, rows) -> {
      ArrayNode array = out.putArray(table);
      for (Map<String, String> row : rows) {
        ObjectNode node = array.addObject();
        row.forEach((column, value) -> {
          if ("id".equals(column)) {
            return;
          }
          String kind = "deleted_by_id".equals(column) ? "user" : references.get(column);
          if (value == null) {
            node.putNull(column);
          } else if (kind != null) {
            node.put(column, ids.token(kind, Long.parseLong(value)));
          } else {
            node.put(column, ids.text(value));
          }
        });
      }
    });
    return out;
  }
}
