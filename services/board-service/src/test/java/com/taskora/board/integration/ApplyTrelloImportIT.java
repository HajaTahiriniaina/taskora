package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import com.taskora.board.support.Json;
import io.restassured.response.Response;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-001, 006, 042 — board-service écrit la commande comme Symfony écrit l'import : chaque
 * colonne relue en base est comparée à l'oracle PHP {@code t0-import.json} d'import-service.
 */
class ApplyTrelloImportIT extends ImportApiTestBase {
  private static final Path ORACLE =
      Path.of("../import-service/src/test/resources/php-oracle/t0-import.json");
  private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  /** « Maintenant » du test, en heure murale de Paris comme Symfony (I-ADR-10 point 7). */
  private static final String CLOCK_WALL =
      LocalDateTime.ofInstant(Fixture.NOW, ZoneId.of("Europe/Paris")).format(WALL);

  private static JsonNode oracle(String name) throws IOException {
    for (JsonNode r : JSON.readTree(Files.readString(ORACLE)).get("results")) {
      if (name.equals(r.get("name").asString())) {
        return r.get("result");
      }
    }
    throw new IllegalStateException("cas absent de l'oracle : " + name);
  }

  private static Object value(Object v) {
    if (v instanceof LocalDateTime date) {
      String wall = date.format(WALL);
      return wall.equals(CLOCK_WALL) || wall.equals(ImportCommands.PARSER_NOW) ? "<now>" : wall;
    }
    if (v instanceof Boolean b) {
      return b ? 1 : 0;
    }
    return v;
  }

  private static List<Map<String, Object>> rows(String sql, int board, String... dropped) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> row : query(sql, board)) {
      Map<String, Object> clean = new LinkedHashMap<>();
      row.forEach((k, v) -> clean.put(k, value(v)));
      for (String k : dropped) {
        clean.remove(k);
      }
      out.add(clean);
    }
    return out;
  }

  private static int number(Object o) {
    return ((Number) o).intValue();
  }

  /** La même projection que {@code runImport} de {@code t0-oracle.php}. */
  private static Map<String, Object> projection(int board) {
    Map<Integer, Integer> numberOf = new HashMap<>();
    query("SELECT id, number FROM taskora.card WHERE board_id = ?", board)
        .forEach(r -> numberOf.put(number(r.get("id")), number(r.get("number"))));
    Map<Integer, Integer> labelIndex = new HashMap<>();
    for (Map<String, Object> r :
        query("SELECT id FROM taskora.label WHERE board_id = ? ORDER BY id", board)) {
      labelIndex.put(number(r.get("id")), labelIndex.size());
    }
    Map<Integer, Integer> listIndex = new HashMap<>();
    query("SELECT id, position FROM taskora.board_list WHERE board_id = ?", board)
        .forEach(r -> listIndex.put(number(r.get("id")), number(r.get("position"))));

    List<Map<String, Object>> cards =
        rows("SELECT * FROM taskora.card WHERE board_id = ? ORDER BY id", board);
    for (Map<String, Object> c : cards) {
      int id = number(c.remove("id"));
      c.remove("board_id");
      c.put("list", listIndex.get(number(c.remove("list_id"))));
      c.put("description", normalizeLinks((String) c.get("description"), board, numberOf));
      c.put(
          "labels",
          query("SELECT label_id FROM taskora.card_label WHERE card_id = ?", id).stream()
              .map(r -> labelIndex.get(number(r.get("label_id"))))
              .sorted()
              .toList());
      c.put(
          "assignees",
          query("SELECT user_id FROM taskora.card_assignee WHERE card_id = ? ORDER BY user_id", id)
              .stream()
              .map(r -> number(r.get("user_id")))
              .toList());
    }

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("board", rows("SELECT * FROM taskora.board WHERE id = ?", board, "id").getFirst());
    out.put(
        "members",
        rows(
            "SELECT * FROM taskora.board_member WHERE board_id = ? ORDER BY id",
            board,
            "id",
            "board_id"));
    out.put(
        "labels",
        rows(
            "SELECT * FROM taskora.label WHERE board_id = ? ORDER BY id", board, "id", "board_id"));
    out.put(
        "lists",
        rows(
            "SELECT * FROM taskora.board_list WHERE board_id = ? ORDER BY id",
            board,
            "id",
            "board_id"));
    out.put("cards", cards);
    out.put("checklist", children("checklist_item", board, numberOf, "id"));
    List<Map<String, Object>> comments = children("comment", board, numberOf, "id");
    comments.forEach(
        c -> c.put("content", normalizeLinks((String) c.get("content"), board, numberOf)));
    out.put("comments", comments);
    List<Map<String, Object>> activities = children("activity", board, numberOf, "id");
    activities.forEach(a -> {
      JsonNode data = JSON.readTree(String.valueOf(a.get("data")));
      a.put("data", data.isEmpty() ? List.of() : JSON.treeToValue(data, Map.class));
    });
    out.put("activities", activities);
    out.put("files", children("trello_import_file", board, numberOf, "id", "board_id"));
    return out;
  }

  private static List<Map<String, Object>> children(
      String table, int board, Map<Integer, Integer> numberOf, String... dropped) {
    List<Map<String, Object>> out =
        rows(
            "SELECT t.* FROM taskora."
                + table
                + " t JOIN taskora.card c ON c.id = t.card_id WHERE c.board_id = ? ORDER BY t.id",
            board,
            dropped);
    out.forEach(r -> r.put("card", numberOf.get(number(r.remove("card_id")))));
    return out;
  }

  private static String normalizeLinks(String text, int board, Map<Integer, Integer> numberOf) {
    if (text == null) {
      return null;
    }
    return Pattern.compile("/boards/" + board + "\\?card=(\\d+)")
        .matcher(text)
        .replaceAll(m -> "/boards/@B?card=@C" + numberOf.get(Integer.parseInt(m.group(1))));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"reference", "edge", "numbering-248"})
  @DisplayName(
      "SC-IMPORT-001 / SC-IMPORT-042 / SC-IMPORT-006 — 201 et chaque colonne identique à l'oracle PHP, cardLinks exact")
  void sameRowsAsSymfony(String name) throws IOException {
    Response r = apply(key(), ImportCommands.frozen(name));
    int board = created(r);
    JsonNode expected = oracle(name);
    assertThat(json(r).get("cardLinks").asInt())
        .as("cardLinks")
        .isEqualTo(expected.get("report").get("cardLinks").asInt());
    JsonNode actual = JSON.readTree(Json.write(projection(board)));
    for (String part :
        List.of(
            "board",
            "members",
            "labels",
            "lists",
            "cards",
            "checklist",
            "comments",
            "activities",
            "files")) {
      assertThat(actual.get(part)).as(part).isEqualTo(expected.get(part));
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-001 — le tableau importé se lit par l'API publique, avec ses cartes, pour l'importateur")
  void readableThroughPublicApi() {
    int board = created(apply(key(), ImportCommands.frozen("reference")));
    Response r = get(alice(), "/api/boards/" + board);
    assertStatus(r, 200);
    assertThat(json(r).get("title").asString())
        .isEqualTo("Projet Lancement 2026 — Édition spéciale");
    assertThat(count("SELECT card_seq FROM taskora.board WHERE id = ?", board)).isEqualTo(99);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-042 — dates écrites sans conversion (heure inexistante comprise), activity.data en encodage PHP, commentaire non nettoyé")
  void rawValues() {
    Map<String, Object> command = ImportCommands.small();
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> cards = (List<Map<String, Object>>) command.get("cards");
    cards.getFirst().put("createdAt", "2026-03-29 02:30:00");
    cards.getFirst().put("dueDate", "2026-10-25 02:30:00");
    cards.get(1).put("archivedAt", "2025-06-15 12:00:00");
    cards.get(1).put("position", -1);
    command.put(
        "activities",
        ImportCommands.arr(
            ImportCommands.obj(
                "card",
                0,
                "userId",
                null,
                "type",
                "moved",
                "data",
                ImportCommands.obj("from", "À faire", "to", "a/b"),
                "createdAt",
                "2026-03-29 02:30:00",
                "externalActor",
                "Inconnu"),
            ImportCommands.obj(
                "card",
                0,
                "userId",
                2,
                "type",
                "completed",
                "data",
                ImportCommands.obj(),
                "createdAt",
                "2025-01-03 08:00:00",
                "externalActor",
                null)));
    String raw = "<script>x</script> & <b>gras</b>";
    command.put(
        "comments",
        ImportCommands.arr(
            ImportCommands.obj(
                "card",
                0,
                "authorId",
                1,
                "externalAuthor",
                "Tiers",
                "content",
                raw,
                "createdAt",
                "2026-03-29 02:30:00")));
    int board = created(apply(command));

    Map<String, Object> card =
        query("SELECT * FROM taskora.card WHERE board_id = ? AND number = 1", board).getFirst();
    assertThat(card.get("created_at")).isEqualTo(LocalDateTime.parse("2026-03-29T02:30:00"));
    assertThat(card.get("due_date")).isEqualTo(LocalDateTime.parse("2026-10-25T02:30:00"));
    assertThat(card.get("created_by_id")).isNull();
    assertThat(card.get("priority")).isEqualTo("none");
    assertThat(count("SELECT position FROM taskora.card WHERE board_id = ? AND number = 2", board))
        .isEqualTo(-1);
    assertThat(
            query(
                    "SELECT a.data FROM taskora.activity a JOIN taskora.card c ON c.id = a.card_id"
                        + " WHERE c.board_id = ? ORDER BY a.id",
                    board)
                .stream()
                .map(r -> r.get("data")))
        .containsExactly("{\"from\":\"\\u00c0 faire\",\"to\":\"a\\/b\"}", "[]");
    assertThat(
            scalar(
                "SELECT m.content FROM taskora.comment m JOIN taskora.card c ON c.id = m.card_id"
                    + " WHERE c.board_id = ?",
                board))
        .isEqualTo(raw);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-042 — 5 000 cartes et 5 Mio de descriptions (lots de 500 lignes et 4 Mio) : tout est écrit, ids relus justes, en moins de 30 s")
  void largeCommand() throws Exception {
    byte[] body = ImportCommands.bytes(ImportCommands.large(5_000, 1_024));
    long start = System.nanoTime();
    HttpResponse<String> r = applyAsync(key(), body).get(150, TimeUnit.SECONDS);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    int board = json(r.body()).get("boardId").asInt();
    assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE board_id = ?", board))
        .isEqualTo(5_000);
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.checklist_item i JOIN taskora.card c ON c.id = i.card_id"
                    + " WHERE c.board_id = ? AND i.content = CONCAT('élément ', c.number)",
                board))
        .as("chaque élément de checklist sur sa carte")
        .isEqualTo(5_000);
    assertThat(elapsed).as("objectif §5.1 point 5").isLessThan(Duration.ofSeconds(30));
  }
}
