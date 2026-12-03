package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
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
 * SC-CARD-010 (étiquettes d'une carte : étiquette d'un autre tableau ignorée en silence, IDOR, V6,
 * activités {@code label_added} / {@code label_removed}). {@code labelIds} est converti comme
 * {@code (array)} puis {@code (int)} de PHP ; la liste remplace les étiquettes de la carte.
 */
class CardLabelsIT extends T2ApiTestBase {
  private static final int URGENT = T2Fixture.LABEL_URGENT; // 2401
  private static final int PAIEMENT = T2Fixture.LABEL_PAIEMENT; // 2402
  private static final int BUG = T2Fixture.LABEL_BUG; // 2403
  private static final int FOREIGN = T2Fixture.LABEL_OTHER_BOARD; // 2411 (tableau B)
  private static final int CARD = T2Fixture.CARD_DETAIL; // 3001 : [Urgent]

  private static final String URGENT_DATA = "{\"name\":\"Urgent\",\"color\":\"#ef4444\"}";
  private static final String PAIEMENT_DATA = "{\"name\":\"paiement\",\"color\":\"#f97316\"}";
  private static final String BUG_DATA = "{\"name\":\"Bug\",\"color\":\"#6366f1\"}";

  private Response labels(int cardId, String rawLabelIds) {
    return t2.updateCard(owner(), cardId, "{\"labelIds\":" + rawLabelIds + "}");
  }

  private static List<String> datas(List<Map<String, Object>> entries) {
    List<String> out = new ArrayList<>();
    entries.forEach(e -> out.add(e.get("type") + " " + e.get("data")));
    return out;
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — {\"labelIds\":[paiement, étiquette d'un autre tableau]} sur une carte [Urgent] : [paiement], l'étrangère ignorée, label_added puis label_removed")
  void foreignLabelIsSilentlyIgnored() {
    long before = LotBCards.lastActivityId();
    Response r = labels(CARD, "[" + PAIEMENT + "," + FOREIGN + "]");
    assertStatus(r, 200);
    assertThat(LotBCards.ints(json(r).get("labelIds"))).containsExactly(PAIEMENT);
    assertThat(LotBCards.labelIds(CARD)).containsExactly(PAIEMENT);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(entries.getFirst(), "label_added", PAIEMENT_DATA, 1);
    LotBCards.assertEntry(entries.get(1), "label_removed", URGENT_DATA, 1);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — IDOR : seulement une étiquette d'un autre tableau → la carte n'en porte aucune (V6), seule l'ancienne est retirée")
  void onlyForeignLabelLeavesTheCardWithoutLabels() {
    long before = LotBCards.lastActivityId();
    Response r = labels(CARD, "[" + FOREIGN + "]");
    assertStatus(r, 200);
    assertThat(json(r).get("labelIds")).isEmpty();
    assertThat(LotBCards.labelIds(CARD)).isEmpty();
    assertThat(datas(LotBCards.activitiesSince(before, CARD)))
        .containsExactly("label_removed " + URGENT_DATA);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.card_label cl JOIN taskora.card c ON c.id = cl.card_id"
                    + " JOIN taskora.label l ON l.id = cl.label_id WHERE c.board_id <> l.board_id"))
        .as("V6 : aucune étiquette d'un autre tableau")
        .isZero();
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — IDOR : les étiquettes du tableau de référence (autre tableau) sont toutes ignorées, y compris par conversion (\"501\", 501.9, \"501abc\")")
  void everyForeignLabelOfAnotherBoardIsIgnored() {
    List<Integer> foreign = new ArrayList<>();
    for (Map<String, Object> row :
        BoardDatabase.query("SELECT id FROM taskora.label WHERE board_id <> 2101 ORDER BY id")) {
      foreign.add(((Number) row.get("id")).intValue());
    }
    assertThat(foreign).contains(501, 502, 503, FOREIGN);
    Response r = labels(CARD, foreign.toString() + "");
    assertStatus(r, 200);
    assertThat(LotBCards.labelIds(CARD)).isEmpty();
    assertStatus(labels(CARD, "[\"501\", 501.9, \"501abc\"]"), 200);
    assertThat(LotBCards.labelIds(CARD))
        .as("\"501\", 501.9 et \"501abc\" valent tous l'étiquette 501 d'un autre tableau")
        .isEmpty();
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — identifiants inexistants, nuls, négatifs, non numériques : ignorés sans erreur")
  void unknownIdsAreIgnored() {
    long before = LotBCards.lastActivityId();
    Response r = labels(CARD, "[99999, 0, -3, \"abc\", null, false, {}, []]");
    assertStatus(r, 200);
    assertThat(json(r).get("labelIds")).isEmpty();
    assertThat(datas(LotBCards.activitiesSince(before, CARD)))
        .containsExactly("label_removed " + URGENT_DATA);
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — conversion (int) de PHP : \"2402\", 2403.7, \"2401abc\" → 2402, 2403, 2401 ; label_added dans l'ordre de la requête")
  void idsAreConvertedLikePhp() {
    long before = LotBCards.lastActivityId();
    Response r = labels(CARD, "[\"2402\", 2403.7, \"2401abc\"]");
    assertStatus(r, 200);
    assertThat(LotBCards.ints(json(r).get("labelIds")))
        .as("triés par id")
        .containsExactly(URGENT, PAIEMENT, BUG);
    assertThat(datas(LotBCards.activitiesSince(before, CARD)))
        .as("Urgent déjà portée : seules les deux nouvelles sont journalisées")
        .containsExactly("label_added " + PAIEMENT_DATA, "label_added " + BUG_DATA);
  }

  @ParameterizedTest(name = "labelIds = {0}")
  @ValueSource(strings = {"2402", "\"2402\"", "{\"a\":2402}", "[2402,2402]", "[\"2402\",2402.0]"})
  @DisplayName(
      "SC-CARD-010 — (array) de PHP : scalaire, objet (ses valeurs) et doublons donnent l'étiquette une seule fois")
  void scalarObjectAndDuplicates(String raw) {
    long before = LotBCards.lastActivityId();
    assertStatus(labels(CARD, raw), 200);
    assertThat(LotBCards.labelIds(CARD)).containsExactly(PAIEMENT);
    assertThat(datas(LotBCards.activitiesSince(before, CARD)))
        .containsExactly("label_added " + PAIEMENT_DATA, "label_removed " + URGENT_DATA);
  }

  @ParameterizedTest(name = "labelIds = {0}")
  @ValueSource(strings = {"null", "[]", "\"\"", "0", "false"})
  @DisplayName(
      "SC-CARD-010 — null, [], \"\", 0, false : toutes les étiquettes de la carte sont retirées")
  void emptyValuesClearTheLabels(String raw) {
    long before = LotBCards.lastActivityId();
    Response r = labels(CARD, raw);
    assertStatus(r, 200);
    assertThat(json(r).get("labelIds")).isEmpty();
    assertThat(LotBCards.labelIds(CARD)).isEmpty();
    assertThat(datas(LotBCards.activitiesSince(before, CARD)))
        .containsExactly("label_removed " + URGENT_DATA);
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — même ensemble (ordre différent, doublon) → aucune entrée d'historique ; labelIds absent → étiquettes inchangées")
  void sameSetWritesNothing() {
    long before = LotBCards.lastActivityId();
    assertStatus(labels(CARD, "[" + URGENT + "]"), 200);
    assertStatus(labels(CARD, "[" + URGENT + "," + URGENT + "]"), 200);
    assertStatus(t2.updateCard(owner(), CARD, "{\"title\":\"Autre titre\"}"), 200);
    assertThat(LotBCards.labelIds(CARD)).containsExactly(URGENT);
    assertThat(LotBCards.typesSince(before, CARD)).containsExactly("renamed");
    long second = LotBCards.lastActivityId();
    assertStatus(labels(T2Fixture.F_ACME_BLOCKING, "[" + BUG + "," + URGENT + "]"), 200);
    assertThat(LotBCards.activitiesSince(second, T2Fixture.F_ACME_BLOCKING))
        .as("3015 porte déjà Urgent et Bug")
        .isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — fiche : labelIds triés par id même si la requête les donne dans un autre ordre ; entrées dans l'ordre de la requête")
  void responseIsSortedActivitiesFollowTheRequest() {
    long before = LotBCards.lastActivityId();
    Response r = labels(T2Fixture.CARD_C, "[" + BUG + "," + URGENT + "," + PAIEMENT + "]");
    assertStatus(r, 200);
    assertThat(LotBCards.ints(json(r).get("labelIds"))).containsExactly(URGENT, PAIEMENT, BUG);
    assertThat(datas(LotBCards.activitiesSince(before, T2Fixture.CARD_C)))
        .containsExactly(
            "label_added " + BUG_DATA,
            "label_added " + URGENT_DATA,
            "label_added " + PAIEMENT_DATA);
    JsonNode again = json(t2.getCard(owner(), T2Fixture.CARD_C));
    assertThat(LotBCards.ints(again.get("labelIds"))).containsExactly(URGENT, PAIEMENT, BUG);
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — l'historique garde le nom et la couleur de l'étiquette au moment de l'action (instantané)")
  void historyKeepsASnapshot() {
    long before = LotBCards.lastActivityId();
    assertStatus(labels(T2Fixture.CARD_C, "[" + PAIEMENT + "]"), 200);
    BoardDatabase.rootExecute(
        "UPDATE taskora.label SET name = 'renommée', color = '#000000' WHERE id = ?", PAIEMENT);
    assertStatus(labels(T2Fixture.CARD_C, "[]"), 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.CARD_C);
    assertThat(datas(entries))
        .containsExactly(
            "label_added " + PAIEMENT_DATA,
            "label_removed {\"name\":\"renomm\\u00e9e\",\"color\":\"#000000\"}");
  }

  @Test
  @DisplayName(
      "SC-CARD-010 — carte d'un autre tableau ou appelant non membre : 404, aucune étiquette modifiée, aucune entrée")
  void accessIsRequired() {
    assertNoWrites(() -> {
      assertError(
          t2.updateCard(owner(), T2Fixture.CARD_B_1, "{\"labelIds\":[]}"),
          404,
          "Ressource introuvable.");
      assertError(
          t2.updateCard(nonMember(), CARD, "{\"labelIds\":[" + PAIEMENT + "]}"),
          404,
          "Ressource introuvable.");
    });
    assertThat(LotBCards.labelIds(CARD)).containsExactly(URGENT);
    assertThat(LotBCards.labelIds(T2Fixture.CARD_B_1)).containsExactly(FOREIGN);
  }
}
