package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-001, SC-CARD-003, SC-CARD-032 (board-service seul) — {@code POST /api/lists/{id}/cards}.
 * Liste « À faire » (2201) : 5 cartes ouvertes, tableau T2 à {@code card_seq} 175. La partie
 * concurrente est dans {@code CardNumberingConcurrencyIT} ; le volet « board-service et Symfony »
 * est au lot compat.
 */
class CreateCardIT extends LotATestBase {
  private static final int LIST = T2Fixture.LIST_TODO;
  private static final int BOARD = T2Fixture.BOARD;

  private static String title(String t) {
    return T2Requests.body("title", t);
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — liste de 5 cartes, card_seq 175 : 201, number 176, position 5, createdBy = l'appelant, compteurs à 0, carte exacte")
  void createsAtTheBottomWithTheNextNumber() {
    long messages = T2Sql.outboxCount();

    Response r = t2.createCard(owner(), LIST, title("Corriger le login"));

    assertStatus(r, 201);
    JsonNode card = json(r);
    int id = card.get("id").asInt();
    assertThat(id).isPositive();
    assertThat(card.get("listId").asInt()).isEqualTo(LIST);
    assertThat(card.get("number").asInt()).isEqualTo(T2Fixture.BOARD_SEQ + 1);
    assertThat(card.get("title").asString()).isEqualTo("Corriger le login");
    assertThat(card.get("description").isNull()).isTrue();
    assertThat(card.get("position").asInt()).isEqualTo(5);
    assertThat(card.get("dueDate").isNull()).isTrue();
    assertThat(card.get("completed").asBoolean()).isFalse();
    assertThat(card.get("archivedAt").isNull()).isTrue();
    assertThat(card.get("cover").isNull()).isTrue();
    assertThat(card.get("coverImage").isNull()).isTrue();
    assertThat(card.get("coverAttachmentId").isNull()).isTrue();
    assertThat(card.get("priority").asString()).isEqualTo("none");
    assertThat(card.get("labelIds")).isEmpty();
    assertThat(card.get("assignees")).isEmpty();
    assertThat(card.get("commentCount").asInt()).isZero();
    assertThat(card.get("attachmentCount").asInt()).isZero();
    assertThat(card.get("checklistTotal").asInt()).isZero();
    assertThat(card.get("checklistDone").asInt()).isZero();
    assertThat(card.get("customValues")).isEmpty();
    assertThat(card.get("customValues").isObject()).isTrue();
    assertAtom(card.get("createdAt"), "2026-11-27T11:00:00+01:00");

    Map<String, Object> row =
        query(
                "SELECT created_by_id, board_id, number, position, list_id FROM taskora.card WHERE id = ?",
                id)
            .getFirst();
    assertThat(row.get("created_by_id")).isEqualTo(Fixture.ALICE);
    assertThat(row.get("board_id")).isEqualTo(BOARD);
    assertThat(T2Sql.cardSeq(BOARD)).isEqualTo(176);
    assertThat(T2Sql.openPositionsContiguous(LIST)).isTrue();
    assertThat(T2Sql.outboxCount()).as("aucune notification à la création").isEqualTo(messages);
    assertThat(verifyReport().counters()).containsEntry("V3.card_seq_behind", 0L);
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — une activité created {list} est écrite dans la transaction (acteur, heure de Paris, data au format PHP)")
  void writesTheCreatedActivity() {
    int id = json(t2.createCard(owner(), LIST, title("Corriger le login"))).get("id").asInt();

    List<Map<String, Object>> activities = T2Sql.activities(id);
    assertThat(activities).hasSize(1);
    Map<String, Object> created = activities.getFirst();
    assertThat(created.get("type")).isEqualTo("created");
    assertThat(created.get("actor_id")).isEqualTo(Fixture.ALICE);
    assertThat(String.valueOf(created.get("created_at"))).isEqualTo("2026-11-27T11:00");
    // json_encode de PHP : l'Unicode est échappé (R5).
    assertThat(T2Sql.activityData(((Number) created.get("id")).intValue()))
        .isEqualTo("{\"list\":\"\\u00c0 faire\"}");
  }

  @Test
  @DisplayName("SC-CARD-001 — tout membre crée une carte (admin, member Symfony, second member)")
  void anyMemberCreates() {
    assertStatus(t2.createCard(admin(), LIST, title("Admin")), 201);
    assertStatus(t2.createCard(member(), LIST, title("Member")), 201);
    assertStatus(t2.createCard(member2(), LIST, title("Member 2")), 201);

    assertThat(T2Sql.openPositions(LIST)).containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
  }

  @Test
  @DisplayName("SC-CARD-001 — liste vide : position 0 ; liste de 75 cartes : position 75")
  void positionIsTheNumberOfOpenCards() {
    assertThat(
            json(t2.createCard(owner(), T2Fixture.LIST_EMPTY, title("Première")))
                .get("position")
                .asInt())
        .isZero();
    assertThat(
            json(t2.createCard(owner(), T2Fixture.LIST_BIG, title("Dernière")))
                .get("position")
                .asInt())
        .isEqualTo(T2Fixture.BIG_CARD_COUNT);
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — création dans une liste archivée acceptée (comportement actuel) : position = cartes ouvertes (2)")
  void createsInAnArchivedList() {
    Response r = t2.createCard(owner(), T2Fixture.LIST_ARCHIVED, title("Dans l'archive"));

    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — titre vide ou blanc : 400 Le champ \"title\" est obligatoire., aucune écriture")
  void emptyTitleIsRefused() {
    assertNoWrites(() -> {
      String message = "Le champ \"title\" est obligatoire.";
      assertError(t2.createCard(owner(), LIST, title("")), 400, message);
      assertError(t2.createCard(owner(), LIST, title("   ")), 400, message);
      assertError(t2.createCard(owner(), LIST, "{}"), 400, message);
    });
    assertThat(T2Sql.cardSeq(BOARD)).as("aucun numéro consommé").isEqualTo(T2Fixture.BOARD_SEQ);
  }

  @Test
  @DisplayName("SC-CARD-001 — 300 caractères : titre tronqué à 255 ; titre trimé")
  void titleIsTruncatedTo255() {
    JsonNode truncated = json(t2.createCard(owner(), LIST, title("é".repeat(300))));
    assertThat(truncated.get("title").asString()).isEqualTo("é".repeat(255));

    JsonNode trimmed = json(t2.createCard(owner(), LIST, title("  Corriger \n")));
    assertThat(trimmed.get("title").asString()).isEqualTo("Corriger");
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — E22 : title non chaîne → 400 Le champ \"title\" doit être une chaîne de caractères., aucune écriture")
  void nonStringTitleIsRefused() {
    assertNoWrites(() -> {
      String message = "Le champ \"title\" doit être une chaîne de caractères.";
      assertError(t2.createCard(owner(), LIST, "{\"title\":123}"), 400, message);
      assertError(t2.createCard(owner(), LIST, "{\"title\":{\"a\":1}}"), 400, message);
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-001 — U13 : JSON invalide ou corps non objet → 400 JSON invalide., aucune écriture")
  void invalidJsonIsRefused() {
    assertNoWrites(() -> {
      assertError(t2.createCard(owner(), LIST, "{"), 400, "JSON invalide.");
      assertError(t2.createCard(owner(), LIST, "[\"x\"]"), 400, "JSON invalide.");
      assertError(t2.createCard(owner(), LIST, "\"x\""), 400, "JSON invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-001 / 030 — non-membre, liste d'un autre tableau ou inexistante : 404 Ressource introuvable., même avec un corps invalide, aucune écriture")
  void nonMemberIsRefused() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.createCard(owner(), LIST, title("Témoin")), 201);
    assertNoWrites(() -> {
      assertError(t2.createCard(nonMember(), LIST, title("Intrus")), 404, "Ressource introuvable.");
      assertError(t2.createCard(nonMember(), LIST, "{"), 404, "Ressource introuvable.");
      assertError(
          t2.createCard(owner(), T2Fixture.LIST_B_OPEN, title("Autre tableau")),
          404,
          "Ressource introuvable.");
      assertError(
          t2.createCard(owner(), 99_999, title("Inexistante")), 404, "Ressource introuvable.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-003 — la carte #175, la plus récente, purgée : la nouvelle carte reçoit #176, jamais #175 (card_seq ne recule pas)")
  void numberIsNeverReusedAfterPurge() {
    int highest = T2Fixture.bigCardNumber(75);
    assertThat(highest).isEqualTo(T2Fixture.BOARD_SEQ);
    BoardDatabase.rootExecute("DELETE FROM taskora.card WHERE id = ?", 4075);
    assertThat(T2Sql.cardNumbers(BOARD)).doesNotContain(highest);

    JsonNode card = json(t2.createCard(owner(), LIST, title("Après purge")));

    assertThat(card.get("number").asInt()).isEqualTo(176);
    assertThat(T2Sql.cardSeq(BOARD)).isEqualTo(176);
    assertThat(verifyReport().counters()).containsEntry("V3.card_seq_behind", 0L);
  }

  @Test
  @DisplayName(
      "SC-CARD-003 — numéros strictement croissants sur des créations successives, dans plusieurs listes")
  void numbersAreStrictlyIncreasing() {
    int previous = T2Fixture.BOARD_SEQ;
    for (int list : List.of(LIST, T2Fixture.LIST_FILTERS, T2Fixture.LIST_EMPTY, LIST)) {
      int number = json(t2.createCard(owner(), list, title("Suite"))).get("number").asInt();
      assertThat(number).isEqualTo(previous + 1);
      previous = number;
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-032 — tableau importé (plus grand idShort 248, carte sans idShort numérotée 249) : la carte créée reçoit 250 ; card_seq = 250 ; V3 vert")
  void continuesAfterAnImport() {
    Response r = t2.createCard(owner(), T2Fixture.LIST_IMPORT, title("Après import"));

    assertStatus(r, 201);
    JsonNode card = json(r);
    assertThat(card.get("number").asInt()).isEqualTo(T2Fixture.BOARD_IMPORTED_SEQ + 1);
    assertThat(card.get("position").asInt()).isEqualTo(T2Fixture.IMPORTED_CARDS.size());
    assertThat(T2Sql.cardSeq(T2Fixture.BOARD_IMPORTED)).isEqualTo(250);
    assertThat(T2Sql.cardNumber(T2Fixture.CARD_NO_ID_SHORT))
        .as("la carte sans idShort garde son numéro")
        .isEqualTo(249);
    assertThat(verifyReport().counters())
        .containsEntry("V3.card_seq_behind", 0L)
        .containsEntry("V3.duplicate_numbers", 0L);
  }
}
