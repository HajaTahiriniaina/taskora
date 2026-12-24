package com.taskora.imports.compat;

import static com.taskora.imports.compat.ImportCompatStack.JSON;

import com.taskora.imports.compat.ImportCompatStack.Account;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Un tableau importé, relu en base (toutes les tables d'IF2) et par les lectures {@code GET} de
 * Symfony. Seuls sont normalisés : les identifiants (remplacés par le rang ou le numéro de carte),
 * l'importateur (comptes jumeaux) et les dates « maintenant » de l'import.
 */
record BoardSnapshot(JsonNode tables, JsonNode reads) {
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

  /**
   * Relit un tableau.
   *
   * @param boardId tableau
   * @param importer compte qui l'a importé
   * @param window intervalle de l'import
   * @param userAliases jetons imposés pour certains comptes (homonymes d'ID1)
   */
  static BoardSnapshot read(
      long boardId, Account importer, Window window, Map<Long, String> userAliases) {
    Ids ids = new Ids(boardId, window);
    ids.put("board", boardId, "B");
    userAliases.forEach((id, token) -> ids.put("user", id, token));
    ids.put("user", importer.id(), "owner");

    Map<String, List<Map<String, String>>> raw = new LinkedHashMap<>();
    raw.put("board", q("SELECT * FROM board WHERE id = ?", boardId));
    raw.put(
        "board_member", q("SELECT * FROM board_member WHERE board_id = ? ORDER BY id", boardId));
    raw.put("label", q("SELECT * FROM label WHERE board_id = ? ORDER BY id", boardId));
    raw.put("board_list", q("SELECT * FROM board_list WHERE board_id = ? ORDER BY id", boardId));
    raw.put("card", q("SELECT * FROM card WHERE board_id = ? ORDER BY number", boardId));
    raw.put(
        "card_label",
        q("SELECT t.* FROM card_label" + OF_CARD + " ORDER BY c.number, t.label_id", boardId));
    raw.put(
        "card_assignee",
        q("SELECT t.* FROM card_assignee" + OF_CARD + " ORDER BY c.number, t.user_id", boardId));
    raw.put(
        "checklist_item",
        q(
            "SELECT t.* FROM checklist_item" + OF_CARD + " ORDER BY c.number, t.position, t.id",
            boardId));
    raw.put(
        "comment", q("SELECT t.* FROM comment" + OF_CARD + " ORDER BY c.number, t.id", boardId));
    raw.put(
        "activity", q("SELECT t.* FROM activity" + OF_CARD + " ORDER BY c.number, t.id", boardId));
    raw.put(
        "trello_import_file",
        q(
            "SELECT t.* FROM trello_import_file t JOIN card c ON c.id = t.card_id"
                + " WHERE t.board_id = ? ORDER BY c.number, t.id",
            boardId));
    raw.put("attachment", q("SELECT t.* FROM attachment" + OF_CARD + " ORDER BY t.id", boardId));
    for (String table : List.of("custom_field", "invitation", "notification")) {
      raw.put(table, q("SELECT * FROM " + table + " WHERE board_id = ? ORDER BY id", boardId));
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

    return new BoardSnapshot(tables(ids, raw), reads(ids, raw, boardId, importer));
  }

  private static List<Map<String, String>> q(String sql, long boardId) {
    return ImportCompatStack.rows(sql, boardId);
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

  /** Cartes dont le détail est lu : une par nature de contenu. */
  private static List<Long> detailed(Map<String, List<Map<String, String>>> raw) {
    List<Long> out = new ArrayList<>();
    List<Map<String, String>> cards = raw.get("card");
    if (!cards.isEmpty()) {
      out.add(Long.parseLong(cards.getFirst().get("id")));
    }
    for (String table :
        List.of(
            "comment",
            "checklist_item",
            "activity",
            "trello_import_file",
            "card_assignee",
            "card_label")) {
      raw.get(table).stream()
          .findFirst()
          .map(row -> Long.parseLong(row.get("card_id")))
          .filter(id -> !out.contains(id))
          .ifPresent(out::add);
    }
    cards.stream()
        .filter(c -> String.valueOf(c.get("description")).contains("?card="))
        .findFirst()
        .map(c -> Long.parseLong(c.get("id")))
        .filter(id -> !out.contains(id))
        .ifPresent(out::add);
    return out;
  }

  private static JsonNode reads(
      Ids ids, Map<String, List<Map<String, String>>> raw, long boardId, Account importer) {
    ObjectNode out = JSON.createObjectNode();
    String board = "/api/boards/" + boardId;
    out.set("board", walk(ids, get(importer, board), "board"));
    out.set("trelloFiles", walk(ids, get(importer, board + "/trello-files"), null));
    String lists =
        raw.get("board_list").stream()
            .map(l -> l.get("id"))
            .reduce((a, b) -> a + "," + b)
            .orElse("");
    JsonNode pages = get(importer, board + "/cards?limit=100&lists=" + lists);
    ObjectNode byList = out.putObject("cards");
    for (Map.Entry<String, JsonNode> page : pages.properties()) {
      byList.set(
          ids.token("list", Long.parseLong(page.getKey())), walk(ids, page.getValue(), "card"));
    }
    out.set("archived", walk(ids, get(importer, board + "/archived"), "card"));
    out.set("archivedLists", walk(ids, get(importer, board + "/archived-lists"), "list"));
    ObjectNode details = out.putObject("details");
    for (long card : detailed(raw)) {
      ObjectNode detail = details.putObject(ids.token("card", card));
      detail.set("card", walk(ids, get(importer, "/api/cards/" + card), "card"));
      detail.set(
          "activity",
          walk(ids, get(importer, "/api/cards/" + card + "/activity?limit=100"), "activity"));
    }
    return out;
  }

  private static JsonNode get(Account account, String path) {
    return ImportCompatStack.get(ImportCompatStack.SYMFONY, account, path);
  }

  /** Nature des objets contenus dans un champ ; « items » et les tableaux nus héritent. */
  private static String kindOf(String field, String inherited) {
    return switch (field) {
      case "lists" -> "list";
      case "labels" -> "label";
      case "members", "assignees", "author", "actor", "createdBy", "uploader", "user" -> "user";
      case "comments" -> "comment";
      case "checklist" -> "checklist";
      case "failures" -> "file";
      case "items" -> inherited;
      default -> null;
    };
  }

  private static JsonNode walk(Ids ids, JsonNode node, String kind) {
    if (node.isArray()) {
      ArrayNode out = JSON.createArrayNode();
      node.forEach(child -> out.add(walk(ids, child, kind)));
      return out;
    }
    if (node.isString()) {
      return JSON.getNodeFactory().stringNode(ids.text(node.asString()));
    }
    if (!node.isObject()) {
      return node;
    }
    boolean importer =
        "user".equals(kind)
            && node.has("id")
            && "owner".equals(ids.token("user", node.get("id").asLong()));
    ObjectNode out = JSON.createObjectNode();
    for (Iterator<Map.Entry<String, JsonNode>> it = node.properties().iterator(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> field = it.next();
      String name = field.getKey();
      JsonNode value = field.getValue();
      String reference =
          switch (name) {
            case "id" -> kind;
            case "boardId" -> "board";
            case "listId" -> "list";
            case "cardId" -> "card";
            default -> null;
          };
      if (importer && ("email".equals(name) || "avatarColor".equals(name))) {
        out.put(name, "<owner>");
      } else if (reference != null && value.isNumber()) {
        // L'auteur externe porte l'identifiant 0.
        out.put(name, value.asLong() == 0 ? "external" : ids.token(reference, value.asLong()));
      } else if ("labelIds".equals(name)) {
        ArrayNode labels = out.putArray(name);
        value.forEach(id -> labels.add(ids.token("label", id.asLong())));
      } else {
        out.set(name, walk(ids, value, kindOf(name, kind)));
      }
    }
    return out;
  }

  /** Première différence entre deux arbres, ou nul : un message lisible même sur 5 000 cartes. */
  static String firstDifference(String path, JsonNode expected, JsonNode actual) {
    if (expected.equals(actual)) {
      return null;
    }
    if (expected.isObject() && actual.isObject()) {
      List<String> expectedNames = new ArrayList<>(expected.propertyNames());
      List<String> actualNames = new ArrayList<>(actual.propertyNames());
      if (!expectedNames.stream()
          .sorted()
          .toList()
          .equals(actualNames.stream().sorted().toList())) {
        return path + " : champs " + expectedNames + " contre " + actualNames;
      }
      for (String name : expectedNames) {
        String found = firstDifference(path + "." + name, expected.get(name), actual.get(name));
        if (found != null) {
          return found;
        }
      }
    }
    if (expected.isArray() && actual.isArray()) {
      for (int i = 0; i < Math.min(expected.size(), actual.size()); i++) {
        String found = firstDifference(path + "[" + i + "]", expected.get(i), actual.get(i));
        if (found != null) {
          return found;
        }
      }
      return path + " : " + expected.size() + " éléments contre " + actual.size();
    }
    return path + " : " + shorten(expected) + " contre " + shorten(actual);
  }

  private static String shorten(JsonNode node) {
    String text = node.toString();
    return text.length() > 300 ? text.substring(0, 300) + "…" : text;
  }
}
