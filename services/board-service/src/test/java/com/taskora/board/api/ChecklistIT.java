package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-012, SC-CARD-046 — checklist d'une carte : ajout ({@code checklist_added}), coche et
 * décoche ({@code checklist_done} / {@code checklist_undone} avec l'<b>ancien</b> contenu),
 * renommage sans activité, suppression ({@code checklist_removed}) ; {@code content} (trim de PHP,
 * obligatoire, 255 points de code, E22) ; {@code done} booléen JSON exigé (E23, {@code null}
 * compris) ; validation complète avant toute écriture ; positions {@code max + 1} (E25 corrigé),
 * lecture par {@code (position, id)} ; compteurs {@code checklistTotal/Done} de l'aperçu et de la
 * fiche. {@code activity.data} comparé en octets (R5).
 */
class ChecklistIT extends T3ApiTestBase {
  private static final int CARD = T3Fixture.CARD_CHECKLIST;

  private static JsonNode item(int id, String content, boolean done, int position) {
    return json(
        "{\"id\":"
            + id
            + ",\"content\":"
            + jsonString(content)
            + ",\"done\":"
            + done
            + ",\"position\":"
            + position
            + "}");
  }

  private JsonNode preview(int listId, int cardId) {
    Response r = t2.listCards(owner(), listId);
    assertStatus(r, 200);
    for (JsonNode c : json(r).get("items")) {
      if (c.get("id").asInt() == cardId) {
        return c;
      }
    }
    throw new AssertionError("carte " + cardId + " absente de la liste " + listId);
  }

  // ------------------------------------------------------------------ ajout

  @Test
  @DisplayName(
      "SC-CARD-012 — POST /cards/{id}/checklist {content:\"  Quatre  \"} → 201 {id, content:"
          + "\"Quatre\", done:false, position:3} ; activité checklist_added {\"item\":\"Quatre\"}"
          + " (octets), acteur, heure de Paris")
  void add() {
    long before = LotBCards.lastActivityId();
    Response r = t3.addItem(member(), CARD, "{\"content\":\"  Quatre  \"}");
    assertStatus(r, 201);
    int id = json(r).get("id").asInt();
    assertThat(json(r)).isEqualTo(item(id, "Quatre", false, 3));
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(), "checklist_added", "{\"item\":\"Quatre\"}", Fixture.CARLA);
    assertThat(checklistRows(CARD))
        .containsExactly(
            "41701:0:false:Un", "41702:1:true:Deux", "41703:2:false:Trois", id + ":3:false:Quatre");
  }

  @Test
  @DisplayName(
      "SC-CARD-012 — contenu non ASCII et « / » : activité encodée selon R5 ({\"item\":\"Caf\\u00e9"
          + " \\/ \\ud83d\\ude00\"})")
  void addEncodesActivityLikeDoctrine() {
    long before = LotBCards.lastActivityId();
    Response r = t3.addItem(owner(), CARD, "{\"content\":\"Café / 😀\"}");
    assertStatus(r, 201);
    assertThat(json(r).get("content").asString()).isEqualTo("Café / 😀");
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "checklist_added",
        "{\"item\":\"Caf\\u00e9 \\/ \\ud83d\\ude00\"}",
        Fixture.ALICE);
  }

  @Test
  @DisplayName("SC-CARD-046 — premier élément d'une carte vierge : position 0")
  void firstItemAtZero() {
    Response r = t3.addItem(owner(), T3Fixture.CARD_BLANK, "{\"content\":\"Premier\"}");
    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-046 (E25 corrigé) — 3 éléments (0, 1, 2), suppression du 2ᵉ, ajout → position 3"
          + " (Symfony : 2, le nombre d'éléments, en doublon) ; positions restantes inchangées")
  void positionAfterDeletionIsMaxPlusOne() {
    assertStatus(t3.deleteItem(owner(), T3Fixture.ITEM_TWO), 204);
    Response r = t3.addItem(owner(), CARD, "{\"content\":\"Après suppression\"}");
    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isEqualTo(3);
    int id = json(r).get("id").asInt();
    assertThat(checklistRows(CARD))
        .containsExactly(
            "41701:0:false:Un", "41703:2:false:Trois", id + ":3:false:Après suppression");
  }

  @Test
  @DisplayName(
      "SC-CARD-046 — checklist héritée à positions en doublon : fiche lue par (position, id), ajout"
          + " en max + 1 (3), ordre stable d'une lecture à l'autre")
  void legacyDuplicatesReadByPositionThenId() {
    int card = T3Fixture.CARD_LEGACY_CHECKLIST;
    JsonNode detail = json(t2.getCard(owner(), card));
    assertThat(ids(detail.get("checklist")))
        .containsExactlyElementsOf(T3Fixture.LEGACY_CHECKLIST_ORDER);
    Response r = t3.addItem(owner(), card, "{\"content\":\"E\"}");
    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isEqualTo(3);
    int id = json(r).get("id").asInt();
    for (int i = 0; i < 3; i++) {
      assertThat(ids(json(t2.getCard(owner(), card)).get("checklist")))
          .containsExactly(41705, 41704, 41706, 41707, id);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-012 — 300 points de code (emoji compris) → 255 premiers, emoji jamais coupé ; trim"
          + " de PHP avant la coupe")
  void truncateTo255CodePoints() {
    String content = " " + "😀".repeat(100) + "y".repeat(200) + " ";
    Response r = t3.addItem(owner(), CARD, "{\"content\":" + jsonString(content) + "}");
    assertStatus(r, 201);
    String expected = "😀".repeat(100) + "y".repeat(155);
    assertThat(json(r).get("content").asString()).isEqualTo(expected);
    assertThat(checklistRows(CARD).getLast()).endsWith(":false:" + expected);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {"{}", "{\"content\":null}", "{\"content\":\"\"}", "{\"content\":\" \\t\\n\"}"})
  @DisplayName(
      "SC-CARD-012 — content absent, null, vide ou blanc → 400 « Le champ \"content\" est"
          + " obligatoire. », aucune écriture, aucune activité")
  void addRequiresContent(String body) {
    assertNoWrites(() ->
        assertError(t3.addItem(owner(), CARD, body), 400, "Le champ \"content\" est obligatoire."));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"{\"content\":12}", "{\"content\":true}", "{\"content\":[\"x\"]}"})
  @DisplayName(
      "SC-CARD-050 (E22) — content non chaîne → 400 « Le champ \"content\" doit être une chaîne de"
          + " caractères. », aucune écriture")
  void addContentType(String body) {
    assertNoWrites(() ->
        assertError(
            t3.addItem(owner(), CARD, body),
            400,
            "Le champ \"content\" doit être une chaîne de caractères."));
  }

  // ------------------------------------------------------------------ modification

  @Test
  @DisplayName(
      "SC-CARD-012 — cocher (done:true) → 200, activité checklist_done {\"item\":\"Un\"} ; décocher"
          + " → checklist_undone {\"item\":\"Deux\"}")
  void toggle() {
    long before = LotBCards.lastActivityId();
    Response r = t3.updateItem(member2(), T3Fixture.ITEM_ONE, "{\"done\":true}");
    assertStatus(r, 200);
    assertThat(json(r)).isEqualTo(item(T3Fixture.ITEM_ONE, "Un", true, 0));
    Response undo = t3.updateItem(member2(), T3Fixture.ITEM_TWO, "{\"done\":false}");
    assertStatus(undo, 200);
    assertThat(json(undo)).isEqualTo(item(T3Fixture.ITEM_TWO, "Deux", false, 1));
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(entries.getFirst(), "checklist_done", "{\"item\":\"Un\"}", Fixture.MARC);
    LotBCards.assertEntry(entries.get(1), "checklist_undone", "{\"item\":\"Deux\"}", Fixture.MARC);
  }

  @Test
  @DisplayName(
      "SC-CARD-012 — {done:true, content:\"Un renommé\"} : une seule activité checklist_done avec"
          + " l'ANCIEN contenu ({\"item\":\"Un\"}), puis renommage")
  void toggleAndRenameUsesOldContent() {
    long before = LotBCards.lastActivityId();
    Response r =
        t3.updateItem(owner(), T3Fixture.ITEM_ONE, "{\"content\":\" Un renommé \",\"done\":true}");
    assertStatus(r, 200);
    assertThat(json(r)).isEqualTo(item(T3Fixture.ITEM_ONE, "Un renommé", true, 0));
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "checklist_done", "{\"item\":\"Un\"}", Fixture.ALICE);
  }

  @Test
  @DisplayName("SC-CARD-012 — renommer seul : 200, aucune activité ; 255 points de code au plus")
  void renameWithoutActivity() {
    long activities = activityCount();
    Response r =
        t3.updateItem(
            owner(), T3Fixture.ITEM_THREE, "{\"content\":" + jsonString("é".repeat(300)) + "}");
    assertStatus(r, 200);
    assertThat(json(r)).isEqualTo(item(T3Fixture.ITEM_THREE, "é".repeat(255), false, 2));
    assertThat(activityCount()).isEqualTo(activities);
  }

  @Test
  @DisplayName(
      "SC-CARD-012 — done identique à l'état (déjà fait → true, pas fait → false) : 200, rien"
          + " n'est écrit, aucune activité ; corps {} → 200 sans écriture")
  void sameDoneDoesNothing() {
    assertNoWrites(() -> {
      Response r = t3.updateItem(owner(), T3Fixture.ITEM_TWO, "{\"done\":true}");
      assertStatus(r, 200);
      assertThat(json(r)).isEqualTo(item(T3Fixture.ITEM_TWO, "Deux", true, 1));
      assertStatus(t3.updateItem(owner(), T3Fixture.ITEM_ONE, "{\"done\":false}"), 200);
      assertStatus(t3.updateItem(owner(), T3Fixture.ITEM_ONE, "{}"), 200);
      assertStatus(t3.updateItem(owner(), T3Fixture.ITEM_ONE, null), 200);
    });
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"done\":null}",
        "{\"done\":\"true\"}",
        "{\"done\":1}",
        "{\"done\":0}",
        "{\"done\":[]}",
        "{\"done\":null,\"content\":\"Renommé\"}"
      })
  @DisplayName(
      "SC-CARD-012 / SC-CARD-050 (E23) — done non booléen JSON (null compris : Symfony décoche)"
          + " → 400 « Le champ \"done\" doit être un booléen. », aucune écriture")
  void doneMustBeBoolean(String body) {
    assertNoWrites(() ->
        assertError(
            t3.updateItem(owner(), T3Fixture.ITEM_TWO, body),
            400,
            "Le champ \"done\" doit être un booléen."));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"done\":true,\"content\":\"\"}",
        "{\"done\":true,\"content\":null}",
        "{\"done\":true,\"content\":\"   \"}"
      })
  @DisplayName(
      "SC-CARD-012 — done valide mais content vide ou null → 400 « Le champ \"content\" est"
          + " obligatoire. » SANS écriture partielle (l'élément n'est pas coché, aucune activité)")
  void noPartialWrite(String body) {
    assertNoWrites(() ->
        assertError(
            t3.updateItem(owner(), T3Fixture.ITEM_ONE, body),
            400,
            "Le champ \"content\" est obligatoire."));
  }

  @Test
  @DisplayName(
      "SC-CARD-050 (E22) — PATCH content non chaîne → 400 « Le champ \"content\" doit être une"
          + " chaîne de caractères. » sans écriture, même avec un done valide")
  void updateContentType() {
    assertNoWrites(() ->
        assertError(
            t3.updateItem(owner(), T3Fixture.ITEM_ONE, "{\"done\":true,\"content\":5}"),
            400,
            "Le champ \"content\" doit être une chaîne de caractères."));
  }

  // ------------------------------------------------------------------ suppression

  @Test
  @DisplayName(
      "SC-CARD-012 — DELETE /checklist/{id} → 204 ; activité checklist_removed {\"item\":\"Deux\"}"
          + " ; positions des autres éléments inchangées (0 et 2)")
  void delete() {
    long before = LotBCards.lastActivityId();
    Response r = t3.deleteItem(admin(), T3Fixture.ITEM_TWO);
    assertStatus(r, 204);
    assertThat(r.asString()).isEmpty();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(), "checklist_removed", "{\"item\":\"Deux\"}", Fixture.BRUNO);
    assertThat(checklistRows(CARD)).containsExactly("41701:0:false:Un", "41703:2:false:Trois");
    assertError(t3.deleteItem(admin(), T3Fixture.ITEM_TWO), 404, "Ressource introuvable.");
  }

  // ------------------------------------------------------------------ compteurs

  @Test
  @DisplayName(
      "SC-CARD-012 — checklistTotal / checklistDone de l'aperçu (liste) et de la fiche suivent"
          + " l'ajout, la coche et la suppression ; checklist de la fiche = éléments par (position,"
          + " id)")
  void counters() {
    int list = T3Fixture.LIST_OPEN;
    assertThat(preview(list, CARD).get("checklistTotal").asInt()).isEqualTo(3);
    assertThat(preview(list, CARD).get("checklistDone").asInt()).isEqualTo(1);
    Response add = t3.addItem(owner(), CARD, "{\"content\":\"Quatre\"}");
    assertStatus(add, 201);
    int added = json(add).get("id").asInt();
    assertStatus(t3.updateItem(owner(), added, "{\"done\":true}"), 200);
    assertStatus(t3.updateItem(owner(), T3Fixture.ITEM_ONE, "{\"done\":true}"), 200);
    assertStatus(t3.deleteItem(owner(), T3Fixture.ITEM_THREE), 204);
    JsonNode p = preview(list, CARD);
    assertThat(p.get("checklistTotal").asInt()).isEqualTo(3);
    assertThat(p.get("checklistDone").asInt()).isEqualTo(3);
    JsonNode detail = json(t2.getCard(owner(), CARD));
    assertThat(detail.get("checklistTotal").asInt()).isEqualTo(3);
    assertThat(detail.get("checklistDone").asInt()).isEqualTo(3);
    assertThat(ids(detail.get("checklist")))
        .containsExactly(T3Fixture.ITEM_ONE, T3Fixture.ITEM_TWO, added);
    JsonNode legacy = preview(list, T3Fixture.CARD_LEGACY_CHECKLIST);
    assertThat(legacy.get("checklistTotal").asInt()).isEqualTo(4);
    assertThat(legacy.get("checklistDone").asInt()).isEqualTo(1);
  }
}
