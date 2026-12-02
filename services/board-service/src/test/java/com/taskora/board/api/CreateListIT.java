package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-LIST-001 (+ points d'accès de SC-LIST-008 utiles aux écritures, E22, U13) — {@code POST
 * /api/boards/{id}/lists}. Le tableau T2 d'Alice porte 8 listes (positions 0 à 7, dont 4 archivées
 * ou dans la corbeille) : la création prend la position 8.
 */
class CreateListIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;

  private static String body(String title) {
    return T2Requests.body("title", title);
  }

  @Test
  @DisplayName(
      "SC-LIST-001 — membre crée « Bloqué » : 201, position 8 (après toutes les listes, archivées et corbeille comprises), cardCount 0")
  void createsAfterAllLists() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    Response r = t2.createList(owner(), BOARD, body("Bloqué"));

    assertStatus(r, 201);
    JsonNode list = json(r);
    assertThat(list.get("id").asInt()).isPositive();
    assertThat(list.get("title").asString()).isEqualTo("Bloqué");
    assertThat(list.get("position").asInt()).isEqualTo(T2Fixture.NEXT_LIST_POSITION_ON_CREATE);
    assertThat(list.get("color").isNull()).isTrue();
    assertThat(list.get("archivedAt").isNull()).isTrue();
    assertThat(list.get("cardCount").asInt()).isZero();
    assertThat(list.size()).as("exactement les 6 champs de List").isEqualTo(6);

    int id = list.get("id").asInt();
    assertThat(T2Sql.listPositions(BOARD)).containsEntry(id, 8);
    assertThat(scalar("SELECT title FROM taskora.board_list WHERE id = ?", id)).isEqualTo("Bloqué");
    assertThat(scalar("SELECT board_id FROM taskora.board_list WHERE id = ?", id))
        .isEqualTo(String.valueOf(BOARD));
    assertThat(T2Sql.openListIds(BOARD))
        .as("la nouvelle liste ferme le tableau")
        .isEqualTo(append(T2Fixture.OPEN_LISTS, id));
    assertThat(T2Sql.activityTotal()).as("aucune activité").isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).as("aucun message").isEqualTo(messages);
  }

  private static List<Integer> append(List<Integer> ids, int id) {
    List<Integer> out = new ArrayList<>(ids);
    out.add(id);
    return out;
  }

  @Test
  @DisplayName("SC-LIST-001 — la liste créée apparaît en dernier dans GET /api/boards/{id}")
  void appearsLastInBoard() {
    int id = json(t2.createList(owner(), BOARD, body("Bloqué"))).get("id").asInt();

    JsonNode lists = json(get(owner(), "/api/boards/" + BOARD)).get("lists");

    List<Integer> ids = new ArrayList<>();
    lists.forEach(n -> ids.add(n.get("id").asInt()));
    assertThat(ids).isEqualTo(append(T2Fixture.OPEN_LISTS, id));
  }

  @Test
  @DisplayName("SC-LIST-001 — tout membre peut créer (admin, member Symfony, member)")
  void anyMemberCreates() {
    assertStatus(t2.createList(admin(), BOARD, body("Admin")), 201);
    assertStatus(t2.createList(member(), BOARD, body("Member")), 201);
    assertStatus(t2.createList(member2(), BOARD, body("Member 2")), 201);
    assertThat(T2Sql.listPositions(BOARD).values()).contains(8, 9, 10);
  }

  @Test
  @DisplayName("SC-LIST-001 — tableau sans liste : position 0")
  void firstListIsPositionZero() {
    BoardDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id, card_seq,"
                + " show_card_numbers) VALUES (2190, 'Vide', 'ocean', '2026-11-01 09:00:00', 1, 0, 1)",
            "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id)"
                + " VALUES ('owner', 0, '2026-11-01 09:00:00', 2190, 1)"));

    Response r = t2.createList(owner(), 2190, body("Première"));

    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-001 — titre vide ou blanc : 400 Le champ \"title\" est obligatoire., aucune écriture")
  void emptyTitleIsRefused() {
    assertNoWrites(() -> {
      assertError(
          t2.createList(owner(), BOARD, body("")), 400, "Le champ \"title\" est obligatoire.");
      assertError(
          t2.createList(owner(), BOARD, body("   ")), 400, "Le champ \"title\" est obligatoire.");
      assertError(t2.createList(owner(), BOARD, "{}"), 400, "Le champ \"title\" est obligatoire.");
    });
  }

  @Test
  @DisplayName("SC-LIST-001 — 200 caractères : titre tronqué à 160 ; le titre est trimé")
  void titleIsTruncatedAndTrimmed() {
    JsonNode truncated = json(t2.createList(owner(), BOARD, body("é".repeat(200))));
    assertThat(truncated.get("title").asString()).isEqualTo("é".repeat(160));

    JsonNode trimmed = json(t2.createList(owner(), BOARD, body("  Bloqué \t")));
    assertThat(trimmed.get("title").asString()).isEqualTo("Bloqué");
  }

  @Test
  @DisplayName(
      "SC-LIST-001 — E22 : title non chaîne → 400 Le champ \"title\" doit être une chaîne de caractères., aucune écriture")
  void nonStringTitleIsRefused() {
    assertNoWrites(() -> {
      String message = "Le champ \"title\" doit être une chaîne de caractères.";
      assertError(t2.createList(owner(), BOARD, "{\"title\":123}"), 400, message);
      assertError(t2.createList(owner(), BOARD, "{\"title\":[\"a\"]}"), 400, message);
      assertError(t2.createList(owner(), BOARD, "{\"title\":true}"), 400, message);
    });
  }

  @Test
  @DisplayName(
      "SC-LIST-001 — U13 : JSON invalide ou corps qui n'est pas un objet → 400 JSON invalide.")
  void invalidJsonIsRefused() {
    assertNoWrites(() -> {
      assertError(t2.createList(owner(), BOARD, "{"), 400, "JSON invalide.");
      assertError(t2.createList(owner(), BOARD, "[1,2]"), 400, "JSON invalide.");
      assertError(t2.createList(owner(), BOARD, "\"Bloqué\""), 400, "JSON invalide.");
      assertError(t2.createList(owner(), BOARD, "12"), 400, "JSON invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-LIST-001 / 008 — non-membre : 404 Tableau introuvable. même avec un corps invalide (accès avant le corps), aucune écriture")
  void nonMemberIsRefusedBeforeTheBody() {
    assertNoWrites(() -> {
      assertError(t2.createList(nonMember(), BOARD, body("Intrus")), 404, "Tableau introuvable.");
      assertError(t2.createList(nonMember(), BOARD, "{"), 404, "Tableau introuvable.");
      assertError(t2.createList(nonMember(), BOARD, "{\"title\":12}"), 404, "Tableau introuvable.");
      assertError(
          t2.createList(owner(), T2Fixture.BOARD_B, body("Autre tableau")),
          404,
          "Tableau introuvable.");
      assertError(
          t2.createList(owner(), Fixture.MISSING_BOARD, body("Inexistant")),
          404,
          "Tableau introuvable.");
    });
  }
}
