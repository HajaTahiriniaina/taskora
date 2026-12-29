package com.taskora.imports.contract;

import com.taskora.imports.support.PhpOracle;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ce qu'un import écrit, dans la forme de la projection de l'oracle PHP (celle de {@code
 * CommandProjection}) : lu dans les tables de Symfony à l'enregistrement, déduit de la commande
 * envoyée à board-service au rejeu. Références par rang ou par numéro de carte, liens internes en
 * {@code /boards/@B?card=@C<numéro>}, dates de l'import en {@code <now>}.
 */
final class ImportSnapshot {
  private static final Pattern LINK = Pattern.compile("/boards/([0-9]+)\\?card=([0-9]+)");
  private static final Pattern WALL =
      Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}");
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

  private static final List<String> SECTIONS =
      List.of(
          "board",
          "members",
          "labels",
          "lists",
          "cards",
          "checklist",
          "comments",
          "activities",
          "files");

  /** Sections sans ordre porté par une référence : triées avant comparaison. */
  private static final List<String> UNORDERED =
      List.of("cards", "checklist", "comments", "activities", "files");

  private ImportSnapshot() {}

  /** Met dans la forme comparée les sections issues de la base ou de la commande. */
  static ObjectNode normalize(Map<String, Object> projection, Window window) {
    ObjectNode out = Golden.JSON.createObjectNode();
    for (String section : SECTIONS) {
      JsonNode value = dates(Golden.JSON.valueToTree(projection.get(section)), window);
      if (UNORDERED.contains(section)) {
        List<JsonNode> rows = new ArrayList<>();
        value.forEach(rows::add);
        rows.sort(java.util.Comparator.comparing(JsonNode::toString));
        var sorted = out.putArray(section);
        rows.forEach(sorted::add);
      } else {
        out.set(section, value);
      }
    }
    return out;
  }

  private static JsonNode dates(JsonNode node, Window window) {
    if (node.isString() && WALL.matcher(node.asString()).matches()) {
      Instant instant =
          LocalDateTime.parse(node.asString(), WALL_FORMAT)
              .atZone(ZoneId.of("Europe/Paris"))
              .toInstant();
      return window.holds(instant) ? Golden.JSON.getNodeFactory().stringNode("<now>") : node;
    }
    if (node.isArray()) {
      var out = Golden.JSON.createArrayNode();
      node.forEach(n -> out.add(dates(n, window)));
      return out;
    }
    if (node.isObject()) {
      var out = Golden.JSON.createObjectNode();
      node.propertyNames().forEach(n -> out.set(n, dates(node.get(n), window)));
      return out;
    }
    return node;
  }

  /** Projection des lignes du tableau {@code board} ; les liens réécrits y sont comptés. */
  static Map<String, Object> read(Connection db, long board, int[] links) throws SQLException {
    Map<Long, Long> numbers = new HashMap<>();
    for (Map<String, String> card :
        q(db, "SELECT id, number FROM card WHERE board_id = ?", board)) {
      numbers.put(number(card, "id"), number(card, "number"));
    }
    java.util.function.Function<String, String> text =
        value -> {
          if (value == null) {
            return null;
          }
          return LINK.matcher(value)
              .replaceAll(m -> {
                links[0]++;
                Long card = numbers.get(Long.parseLong(m.group(2)));
                boolean same = Long.parseLong(m.group(1)) == board && card != null;
                return same ? "/boards/@B?card=@C" + card : "?" + m.group();
              });
        };
    for (String table : List.of("custom_field", "invitation", "notification")) {
      if (!q(db, "SELECT id FROM " + table + " WHERE board_id = ?", board).isEmpty()) {
        throw new IllegalStateException("Symfony a écrit dans " + table);
      }
    }

    Map<String, Object> out = new LinkedHashMap<>();
    Map<String, String> b = q(db, "SELECT * FROM board WHERE id = ?", board).getFirst();
    out.put(
        "board",
        map(
            "title", b.get("title"),
            "description", b.get("description"),
            "background", b.get("background"),
            "card_seq", number(b, "card_seq"),
            "owner_id", number(b, "owner_id")));
    out.put(
        "members",
        q(db, "SELECT user_id FROM board_member WHERE board_id = ? ORDER BY id", board).stream()
            .map(r -> number(r, "user_id"))
            .toList());
    List<Map<String, String>> labels =
        q(db, "SELECT * FROM label WHERE board_id = ? ORDER BY id", board);
    out.put(
        "labels",
        labels.stream().map(r -> map("name", r.get("name"), "color", r.get("color"))).toList());
    List<Map<String, String>> lists =
        q(db, "SELECT * FROM board_list WHERE board_id = ? ORDER BY id", board);
    out.put(
        "lists",
        lists.stream()
            .map(r ->
                map(
                    "title", r.get("title"),
                    "position", number(r, "position"),
                    "archived_at", r.get("archived_at")))
            .toList());
    Map<Long, Long> listIndex = index(lists);
    Map<Long, Long> labelIndex = index(labels);

    List<Object> cards = new ArrayList<>();
    for (Map<String, String> c : q(db, "SELECT * FROM card WHERE board_id = ?", board)) {
      long id = number(c, "id");
      List<Long> tags = new ArrayList<>();
      for (var r : q(db, "SELECT label_id FROM card_label WHERE card_id = ?", id)) {
        tags.add(labelIndex.get(number(r, "label_id")));
      }
      Collections.sort(tags);
      List<Long> assignees = new ArrayList<>();
      for (var r : q(db, "SELECT user_id FROM card_assignee WHERE card_id = ?", id)) {
        assignees.add(number(r, "user_id"));
      }
      Collections.sort(assignees);
      cards.add(
          map(
              "number", number(c, "number"),
              "title", c.get("title"),
              "description", text.apply(c.get("description")),
              "position", number(c, "position"),
              "due_date", c.get("due_date"),
              "completed", number(c, "completed"),
              "archived_at", c.get("archived_at"),
              "cover", c.get("cover"),
              "created_at", c.get("created_at"),
              "list", listIndex.get(number(c, "list_id")),
              "labels", tags,
              "assignees", assignees));
    }
    out.put("cards", cards);
    String ofCard = " t JOIN card c ON c.id = t.card_id WHERE c.board_id = ?";
    out.put(
        "checklist",
        q(db, "SELECT c.number AS card, t.* FROM checklist_item" + ofCard, board).stream()
            .map(r ->
                map(
                    "card", number(r, "card"),
                    "content", r.get("content"),
                    "done", number(r, "done"),
                    "position", number(r, "position")))
            .toList());
    out.put(
        "comments",
        q(db, "SELECT c.number AS card, t.* FROM comment" + ofCard + " ORDER BY t.id", board)
            .stream()
            .map(r ->
                map(
                    "card", number(r, "card"),
                    "author_id", optional(r, "author_id"),
                    "external_author", r.get("external_author"),
                    "content", text.apply(r.get("content")),
                    "created_at", r.get("created_at")))
            .toList());
    out.put(
        "activities",
        q(db, "SELECT c.number AS card, t.* FROM activity" + ofCard + " ORDER BY t.id", board)
            .stream()
            .map(r ->
                map(
                    "card", number(r, "card"),
                    "actor_id", optional(r, "actor_id"),
                    "external_actor", r.get("external_actor"),
                    "type", r.get("type"),
                    "data", data(r.get("data")),
                    "created_at", r.get("created_at")))
            .toList());
    out.put(
        "files",
        q(
                db,
                "SELECT c.number AS card, t.* FROM trello_import_file t JOIN card c ON c.id ="
                    + " t.card_id WHERE t.board_id = ?",
                board)
            .stream()
            .map(r ->
                map(
                    "card", number(r, "card"),
                    "trello_id", r.get("trello_id"),
                    "url", r.get("url"),
                    "name", r.get("name"),
                    "bytes", number(r, "bytes"),
                    "date", r.get("date"),
                    "uploader_id", optional(r, "uploader_id"),
                    "cover", number(r, "cover"),
                    "status", r.get("status")))
            .toList());
    return out;
  }

  private static Object data(String json) {
    return json == null
        ? Map.of()
        : PhpOracle.javaEmptyAsMap(Golden.JSON.readTree(json.getBytes(StandardCharsets.UTF_8)));
  }

  private static Map<Long, Long> index(List<Map<String, String>> rows) {
    Map<Long, Long> out = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      out.put(number(rows.get(i), "id"), (long) i);
    }
    return out;
  }

  private static long number(Map<String, String> row, String column) {
    String value = row.get(column);
    return "true".equals(value) ? 1 : "false".equals(value) ? 0 : Long.parseLong(value);
  }

  private static Long optional(Map<String, String> row, String column) {
    return row.get(column) == null ? null : number(row, column);
  }

  private static Map<String, Object> map(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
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
}
