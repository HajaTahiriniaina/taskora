package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Json;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-011 — étiquettes du tableau : création, modification, suppression par tout membre ;
 * {@code name} (trim de PHP, obligatoire, 60 points de code), {@code color} (absente ou {@code
 * null} → {@code #6366f1}, chaîne exigée, 20 points de code au plus, aucune autre validation) ;
 * {@code PATCH} avec {@code null} → champ ignoré (parité {@code isset}) ; suppression → plus aucune
 * ligne {@code card_label}, aucune activité ; aucune outbox.
 */
class BoardLabelsIT extends T3ApiTestBase {
  private static final int BOARD = T3Fixture.BOARD;
  private static final int E = T3Fixture.LABEL_E;
  private static final int URGENT = T3Fixture.LABEL_URGENT;

  private static JsonNode label(int id, String name, String color) {
    return json(Json.write(Map.of("id", id, "name", name, "color", color)));
  }

  private static List<String> boardLabels() {
    List<String> out = new ArrayList<>();
    BoardDatabase.query(
            "SELECT id, name, color FROM taskora.label WHERE board_id = ? ORDER BY id", BOARD)
        .forEach(r -> out.add(r.get("id") + ":" + r.get("name") + ":" + r.get("color")));
    return out;
  }

  // ------------------------------------------------------------------ création

  @Test
  @DisplayName(
      "SC-CARD-011 — POST /boards/{id}/labels {name:\"  Client  \", color:\"#22c55e\"} par un"
          + " member → 201 {id, name:\"Client\", color:\"#22c55e\"}, ligne écrite, aucune activité,"
          + " aucune outbox")
  void create() {
    long activities = activityCount();
    Response r = t3.createLabel(member(), BOARD, "{\"name\":\"  Client  \",\"color\":\"#22c55e\"}");
    assertStatus(r, 201);
    int id = json(r).get("id").asInt();
    assertThat(json(r)).isEqualTo(label(id, "Client", "#22c55e"));
    assertThat(labelRow(id)).containsEntry("name", "Client").containsEntry("color", "#22c55e");
    assertThat(((Number) labelRow(id).get("board_id")).intValue()).isEqualTo(BOARD);
    assertThat(activityCount()).as("aucune activité").isEqualTo(activities);
    assertThat(BoardDatabase.outboxCount()).as("aucune outbox en T3").isZero();
    JsonNode board = json(get(owner(), "/api/boards/" + BOARD));
    List<Integer> ids = new ArrayList<>();
    board.get("labels").forEach(l -> ids.add(l.get("id").asInt()));
    assertThat(ids).contains(id, E, URGENT);
  }

  @Test
  @DisplayName(
      "SC-CARD-011 — color absente ou null → #6366f1 ; chaîne vide acceptée telle quelle (parité,"
          + " aucune validation) ; 20 points de code acceptés")
  void colorDefaultsAndParity() {
    Response absent = t3.createLabel(owner(), BOARD, "{\"name\":\"Sans couleur\"}");
    assertStatus(absent, 201);
    assertThat(json(absent).get("color").asString()).isEqualTo("#6366f1");
    Response nul = t3.createLabel(owner(), BOARD, "{\"name\":\"Nulle\",\"color\":null}");
    assertStatus(nul, 201);
    assertThat(json(nul).get("color").asString()).isEqualTo("#6366f1");
    Response empty = t3.createLabel(owner(), BOARD, "{\"name\":\"Vide\",\"color\":\"\"}");
    assertStatus(empty, 201);
    assertThat(json(empty).get("color").asString()).isEmpty();
    assertThat(labelRow(json(empty).get("id").asInt())).containsEntry("color", "");
    String twenty = "é".repeat(19) + "😀";
    Response max =
        t3.createLabel(owner(), BOARD, "{\"name\":\"Max\",\"color\":" + jsonString(twenty) + "}");
    assertStatus(max, 201);
    assertThat(json(max).get("color").asString()).isEqualTo(twenty);
    Response free =
        t3.createLabel(owner(), BOARD, "{\"name\":\"Libre\",\"color\":\"pas une couleur\"}");
    assertStatus(free, 201);
    assertThat(json(free).get("color").asString()).isEqualTo("pas une couleur");
  }

  @Test
  @DisplayName(
      "SC-CARD-011 — name de 80 points de code (emoji compris) → 60 premiers points de code,"
          + " emoji jamais coupé ; trim de PHP (espace, \\t, \\n, \\r, \\0, \\x0B)")
  void nameTrimAndTruncate() {
    String eighty = "😀".repeat(30) + "x".repeat(50);
    Response r = t3.createLabel(owner(), BOARD, "{\"name\":" + jsonString(eighty) + "}");
    assertStatus(r, 201);
    String expected = "😀".repeat(30) + "x".repeat(30);
    assertThat(json(r).get("name").asString()).isEqualTo(expected);
    assertThat(expected.codePointCount(0, expected.length())).isEqualTo(60);
    assertThat(labelRow(json(r).get("id").asInt())).containsEntry("name", expected);

    Response trimmed =
        t3.createLabel(owner(), BOARD, "{\"name\":\"\\t\\n\\r\\u0000\\u000b Bug \\u0000\"}");
    assertStatus(trimmed, 201);
    assertThat(json(trimmed).get("name").asString()).isEqualTo("Bug");
    // L'espace insécable n'est pas retiré par trim de PHP.
    Response nbsp = t3.createLabel(owner(), BOARD, "{\"name\":\"\\u00a0Bug\"}");
    assertStatus(nbsp, 201);
    assertThat(json(nbsp).get("name").asString()).isEqualTo("\u00a0Bug");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"name\":null}",
        "{\"name\":\"\"}",
        "{\"name\":\"   \"}",
        "{\"name\":\"\\t\\n\"}"
      })
  @DisplayName(
      "SC-CARD-011 — name absent, null, vide ou blanc → 400 « Le champ \"name\" est obligatoire. »,"
          + " aucune écriture")
  void nameRequired(String body) {
    assertNoWrites(() ->
        assertError(
            t3.createLabel(owner(), BOARD, body), 400, "Le champ \"name\" est obligatoire."));
  }

  @Test
  @DisplayName(
      "SC-CARD-011 / SC-CARD-050 (E22) — color 12 (nombre) → 400 « Le champ \"color\" doit être"
          + " une chaîne de caractères. » ; color de 21 points de code → 400 « Couleur invalide. »"
          + " (Symfony : 500) ; name non chaîne → 400 ; aucune écriture")
  void typeErrors() {
    assertNoWrites(() -> {
      assertError(
          t3.createLabel(owner(), BOARD, "{\"name\":\"x\",\"color\":12}"),
          400,
          "Le champ \"color\" doit être une chaîne de caractères.");
      assertError(
          t3.createLabel(
              owner(), BOARD, "{\"name\":\"x\",\"color\":" + jsonString("a".repeat(21)) + "}"),
          400,
          "Couleur invalide.");
      assertError(
          t3.createLabel(
              owner(), BOARD, "{\"name\":\"x\",\"color\":" + jsonString("😀".repeat(21)) + "}"),
          400,
          "Couleur invalide.");
      assertError(
          t3.createLabel(owner(), BOARD, "{\"name\":12}"),
          400,
          "Le champ \"name\" doit être une chaîne de caractères.");
      assertError(
          t3.createLabel(owner(), BOARD, "{\"name\":[\"x\"]}"),
          400,
          "Le champ \"name\" doit être une chaîne de caractères.");
      assertError(
          t3.createLabel(owner(), BOARD, "{\"name\":\"x\",\"color\":true}"),
          400,
          "Le champ \"color\" doit être une chaîne de caractères.");
    });
  }

  // ------------------------------------------------------------------ modification

  @Test
  @DisplayName(
      "SC-CARD-011 — PATCH /labels/{id} {name, color} → 200 {id, name, color} ; aucune activité ;"
          + " les cartes qui portent l'étiquette la voient renommée")
  void update() {
    long activities = activityCount();
    Response r = t3.updateLabel(admin(), E, "{\"name\":\" Priorité \",\"color\":\"#000000\"}");
    assertStatus(r, 200);
    assertThat(json(r)).isEqualTo(label(E, "Priorité", "#000000"));
    assertThat(labelRow(E)).containsEntry("name", "Priorité").containsEntry("color", "#000000");
    assertThat(activityCount()).isEqualTo(activities);
    assertThat(LotBCards.labelIds(T3Fixture.CARD_1)).containsExactly(E);
  }

  @Test
  @DisplayName(
      "SC-CARD-011 — PATCH avec name:null et color:null → ignorés (parité isset) : 200, étiquette"
          + " inchangée, aucune écriture ; {} → 200 sans écriture")
  void nullsAreIgnored() {
    assertNoWrites(() -> {
      Response r = t3.updateLabel(owner(), E, "{\"name\":null,\"color\":null}");
      assertStatus(r, 200);
      assertThat(json(r)).isEqualTo(label(E, "E t3", "#ef4444"));
      Response empty = t3.updateLabel(owner(), E, "{}");
      assertStatus(empty, 200);
      assertThat(json(empty)).isEqualTo(label(E, "E t3", "#ef4444"));
      assertStatus(t3.updateLabel(owner(), E, null), 200);
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-011 — PATCH name seul : couleur inchangée ; color seule : nom inchangé ; color \"\""
          + " acceptée")
  void partialUpdate() {
    assertThat(json(t3.updateLabel(owner(), E, "{\"name\":\"Renommée\"}")))
        .isEqualTo(label(E, "Renommée", "#ef4444"));
    assertThat(json(t3.updateLabel(owner(), E, "{\"color\":\"\"}")))
        .isEqualTo(label(E, "Renommée", ""));
  }

  @Test
  @DisplayName(
      "SC-CARD-011 / SC-CARD-050 — PATCH name vide, blanc ou non chaîne, color de 21 points de code"
          + " ou non chaîne → 400, rien n'est écrit (pas même le champ valide envoyé avec)")
  void updateRefusals() {
    assertNoWrites(() -> {
      assertError(
          t3.updateLabel(owner(), E, "{\"name\":\"  \"}"),
          400,
          "Le champ \"name\" est obligatoire.");
      assertError(
          t3.updateLabel(owner(), E, "{\"name\":\"\",\"color\":\"#000000\"}"),
          400,
          "Le champ \"name\" est obligatoire.");
      assertError(
          t3.updateLabel(
              owner(), E, "{\"name\":\"Ok\",\"color\":" + jsonString("b".repeat(21)) + "}"),
          400,
          "Couleur invalide.");
      assertError(
          t3.updateLabel(owner(), E, "{\"color\":12}"),
          400,
          "Le champ \"color\" doit être une chaîne de caractères.");
      assertError(
          t3.updateLabel(owner(), E, "{\"name\":false}"),
          400,
          "Le champ \"name\" doit être une chaîne de caractères.");
    });
  }

  // ------------------------------------------------------------------ suppression

  @Test
  @DisplayName(
      "SC-CARD-011 — DELETE /labels/{id} de l'étiquette E portée par 10 cartes → 204, plus aucune"
          + " ligne card_label de E, étiquette supprimée, aucune activité label_removed, les autres"
          + " étiquettes et les cartes intactes")
  void delete() {
    long activities = activityCount();
    List<String> others = new ArrayList<>(boardLabels());
    others.removeIf(l -> l.startsWith(E + ":"));
    Response r = t3.deleteLabel(member(), E);
    assertStatus(r, 204);
    assertThat(r.asString()).isEmpty();
    assertThat(labelRow(E)).isNull();
    assertThat(count("SELECT COUNT(*) FROM taskora.card_label WHERE label_id = ?", E)).isZero();
    assertThat(activityCount()).as("aucune activité label_removed").isEqualTo(activities);
    assertThat(boardLabels()).containsExactlyElementsOf(others);
    for (int card : T3Fixture.CARDS_E_F) {
      assertThat(LotBCards.labelIds(card)).isEmpty();
      assertStatus(t2.getCard(owner(), card), 200);
    }
    assertThat(LotBCards.labelIds(T3Fixture.CARD_LEGACY_VALUES)).containsExactly(URGENT);
    assertThat(
            count("SELECT COUNT(*) FROM taskora.card_label WHERE label_id = ?", T3Fixture.LABEL_B))
        .isEqualTo(1);
    // Deuxième suppression : l'étiquette n'existe plus.
    assertError(t3.deleteLabel(member(), E), 404, "Ressource introuvable.");
    assertThat(BoardDatabase.outboxCount()).isZero();
  }

  @Test
  @DisplayName("SC-CARD-011 — DELETE : un corps éventuel est ignoré (même un corps non JSON)")
  void deleteIgnoresBody() {
    assertStatus(send("DELETE", owner(), "/api/labels/" + URGENT, "{"), 204);
    assertThat(labelRow(URGENT)).isNull();
  }
}
