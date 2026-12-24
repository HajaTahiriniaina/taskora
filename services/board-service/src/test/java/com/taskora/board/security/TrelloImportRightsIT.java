package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-IMPORT-045 — droits et références revérifiés par board : 400 {@code Le champ "<chemin>" est
 * invalide.}, rien d'écrit, aucune valeur dans les journaux. Utilisateur 5 : aucun tableau commun
 * avec l'importateur ; 3 : voisin, mais absent de {@code memberIds}.
 */
@ExtendWith(OutputCaptureExtension.class)
class TrelloImportRightsIT extends ImportApiTestBase {
  private static final String MARK = "valeur-sentinelle-45";

  @SuppressWarnings("unchecked")
  private static Map<String, Object> first(Map<String, Object> command, String array) {
    return (Map<String, Object>) ((List<Object>) command.get(array)).getFirst();
  }

  @SuppressWarnings("unchecked")
  private static void add(Map<String, Object> command, String array, Object item) {
    ((List<Object>) command.get(array)).add(item);
  }

  private static Arguments forged(String path, String what, Consumer<Map<String, Object>> change) {
    return Arguments.of(what, Pattern.quote(path), change);
  }

  private static Arguments field(String path, String array, String name, Object value) {
    return forged(path, path + " = " + value, c -> first(c, array).put(name, value));
  }

  static Stream<Arguments> forgedCommands() {
    List<Arguments> out = new ArrayList<>();
    out.add(forged("ownerId", "propriétaire inconnu", c -> c.put("ownerId", 9_999)));
    out.add(
        forged(
            "memberIds[0]",
            "membre sans tableau commun",
            c -> c.put("memberIds", ImportCommands.arr(5))));
    out.add(
        forged(
            "memberIds[1]",
            "membre inconnu",
            c -> c.put("memberIds", ImportCommands.arr(2, 9_999))));
    out.add(field("cards[0].assigneeIds[0]", "cards", "assigneeIds", ImportCommands.arr(3)));
    out.add(field("comments[0].authorId", "comments", "authorId", 3));
    out.add(field("activities[0].userId", "activities", "userId", 5));
    out.add(field("files[0].uploaderId", "files", "uploaderId", 5));
    out.add(field("cards[0].list", "cards", "list", 1));
    out.add(field("cards[0].labels[0]", "cards", "labels", ImportCommands.arr(1)));
    out.add(field("comments[0].card", "comments", "card", 2));
    out.add(field("activities[0].card", "activities", "card", -1));
    out.add(field("files[0].card", "files", "card", 2));
    out.add(field("cards[0].number", "cards", "number", 3));
    out.add(field("cards[0].number", "cards", "number", 0));
    out.add(
        Arguments.of(
            "numéro en double",
            "cards\\[[01]\\]\\.number",
            (Consumer<Map<String, Object>>) c -> first(c, "cards").put("number", 2)));
    out.add(
        Arguments.of(
            "trelloId en double",
            "files\\[[01]\\]\\.trelloId",
            (Consumer<Map<String, Object>>)
                c -> add(c, "files", ImportCommands.file(1, "67c2daa0165be31978af1c44"))));
    out.add(forged("version", "version 2", c -> c.put("version", 2)));
    out.add(forged("inconnu", "champ inconnu à la racine", c -> c.put("inconnu", MARK)));
    out.add(
        forged(
            "cards[0].inconnu",
            "champ inconnu dans une carte",
            c -> first(c, "cards").put("inconnu", MARK)));
    out.add(field("cards[0].title", "cards", "title", ""));
    out.add(field("cards[0].title", "cards", "title", "x".repeat(256)));
    out.add(field("cards[0].position", "cards", "position", -2));
    out.add(field("cards[0].createdAt", "cards", "createdAt", "2025-13-40 99:00:00"));
    out.add(field("cards[0].cover", "cards", "cover", "rouge"));
    out.add(field("labels[0].color", "labels", "color", "#GGGGGG"));
    out.add(field("lists[0].title", "lists", "title", "x".repeat(161)));
    out.add(field("activities[0].type", "activities", "type", MARK));
    out.add(field("files[0].trelloId", "files", "trelloId", ""));
    out.add(field("files[0].bytes", "files", "bytes", 3_000_000_000L));
    out.add(
        forged(
            "board.background",
            "fond inconnu",
            c -> {
              Map<String, Object> board = new LinkedHashMap<>();
              board.put("title", MARK);
              board.put("description", null);
              board.put("background", "sand");
              c.put("board", board);
            }));
    return out.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("forgedCommands")
  @DisplayName(
      "SC-IMPORT-045 — commande forgée : 400 avec le chemin du champ, rien d'écrit, aucune valeur au journal")
  void refused(
      String what, String path, Consumer<Map<String, Object>> change, CapturedOutput output) {
    Map<String, Object> command = ImportCommands.small();
    first(command, "comments").put("content", MARK);
    change.accept(command);
    Map<String, Object> before = everything();
    Response r = apply(command);
    assertStatus(r, 400);
    assertThat(json(r).get("error").asString())
        .matches("Le champ \"" + path + "\" est invalide\\.");
    assertNothingWritten(before);
    assertThat(output.getAll()).doesNotContain(MARK);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"", "{", "[]", "null", "\"texte\"", "{\"version\":1,}"})
  @DisplayName("SC-IMPORT-045 — corps qui n'est pas un objet JSON : 400 JSON invalide.")
  void notJson(String body) {
    Map<String, Object> before = everything();
    assertError(apply(key(), body.getBytes(StandardCharsets.UTF_8)), 400, "JSON invalide.");
    assertNothingWritten(before);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-045 — voisin par un tableau de la corbeille accepté (EI9) ; propriétaire seul accepté")
  void trashedNeighbourAccepted() {
    Map<String, Object> command = ImportCommands.small();
    command.put("memberIds", ImportCommands.arr(2, 6));
    int board = created(apply(command));
    assertThat(count("SELECT COUNT(*) FROM taskora.board_member WHERE board_id = ?", board))
        .isEqualTo(3);
  }
}
