package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-LIST-003, SC-LIST-011 (E22, E29) — {@code POST /api/boards/{id}/lists/reorder}. Listes
 * ouvertes du tableau T2 : 2201 (0), 2202 (1), 2203 (2), 2204 (3) ; archivées 2205 (4), 2207 (6) ;
 * dans la corbeille 2206 (5), 2208 (7).
 */
@Import(SqlCounter.class)
class ReorderListsIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final int TODO = T2Fixture.LIST_TODO;
  private static final int DOING = T2Fixture.LIST_FILTERS;
  private static final int DONE = T2Fixture.LIST_EMPTY;
  private static final int BIG = T2Fixture.LIST_BIG;

  private List<Integer> shellOrder() {
    return LotAPositions.ids(json(get(owner(), "/api/boards/" + BOARD)).get("lists"));
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — ids [Terminé, À faire, En cours, Grande liste] : 200 {ok:true}, positions 0..3, ordre persistant dans GET /api/boards/{id}")
  void reordersOpenLists() {
    Response r = t2.reorderLists(owner(), BOARD, List.of(DONE, TODO, DOING, BIG));

    assertStatus(r, 200);
    assertThat(json(r)).isEqualTo(json("{\"ok\":true}"));
    assertThat(T2Sql.listPositions(BOARD))
        .containsEntry(DONE, 0)
        .containsEntry(TODO, 1)
        .containsEntry(DOING, 2)
        .containsEntry(BIG, 3);
    assertThat(shellOrder()).containsExactly(DONE, TODO, DOING, BIG);
    assertThat(shellOrder())
        .as("persistant après rechargement")
        .containsExactly(DONE, TODO, DOING, BIG);
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — les listes archivées ou dans la corbeille ne sont pas concernées, même citées")
  void archivedAndTrashedListsAreUntouched() {
    Map<Integer, Integer> before = T2Sql.listPositions(BOARD);

    assertStatus(
        t2.reorderLists(
            owner(),
            BOARD,
            List.of(
                T2Fixture.LIST_ARCHIVED,
                T2Fixture.LIST_TRASHED,
                T2Fixture.LIST_ARCHIVED_2,
                T2Fixture.LIST_TRASHED_2,
                DOING)),
        200);

    Map<Integer, Integer> after = T2Sql.listPositions(BOARD);
    assertThat(after.get(DOING)).as("l'indice des listes citées est consommé").isEqualTo(4);
    for (int closed :
        List.of(
            T2Fixture.LIST_ARCHIVED,
            T2Fixture.LIST_TRASHED,
            T2Fixture.LIST_ARCHIVED_2,
            T2Fixture.LIST_TRASHED_2)) {
      assertThat(after.get(closed)).as("liste %d", closed).isEqualTo(before.get(closed));
    }
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — ids d'une liste d'un autre tableau ou inconnus : ignorés (pas d'IDOR), ils occupent leur indice")
  void foreignAndUnknownIdsAreIgnored() {
    Map<Integer, Integer> boardB = T2Sql.listPositions(T2Fixture.BOARD_B);

    Response r =
        t2.reorderLists(owner(), BOARD, List.of(99_999, T2Fixture.LIST_B_OPEN, DONE, TODO));

    assertStatus(r, 200);
    assertThat(T2Sql.listPositions(BOARD))
        .containsEntry(DONE, 2)
        .containsEntry(TODO, 3)
        .containsEntry(DOING, 1)
        .containsEntry(BIG, 3);
    assertThat(T2Sql.listPositions(T2Fixture.BOARD_B)).as("autre tableau intact").isEqualTo(boardB);
  }

  @Test
  @DisplayName(
      "SC-LIST-011 — E29 : [Terminé, À faire, À faire] retient la première occurrence ; listes absentes inchangées, ordre départagé par position puis id")
  void firstOccurrenceWins() {
    assertStatus(t2.reorderLists(owner(), BOARD, List.of(DONE, TODO, TODO)), 200);

    assertThat(T2Sql.listPositions(BOARD))
        .containsEntry(DONE, 0)
        .containsEntry(TODO, 1)
        .containsEntry(DOING, 1)
        .containsEntry(BIG, 3);
    assertThat(shellOrder())
        .as("position 1 : 2201 avant 2202")
        .containsExactly(DONE, TODO, DOING, BIG);
  }

  @Test
  @DisplayName("SC-LIST-011 — [A,A,C] : A=0 et C=2 conservées (aucune modification observable)")
  void documentedDuplicateExample() {
    assertNoWrites(
        () -> assertStatus(t2.reorderLists(owner(), BOARD, List.of(TODO, TODO, DONE)), 200));
  }

  @Test
  @DisplayName(
      "SC-LIST-011 — éléments convertis comme intval de PHP : \"2203\" vaut 2203, \"abc\" vaut 0 (aucune liste)")
  void elementsAreConvertedLikeIntval() {
    assertStatus(t2.reorderLists(owner(), BOARD, "{\"ids\":[\"abc\",\"2203\",2201.9, true]}"), 200);

    assertThat(T2Sql.listPositions(BOARD))
        .as("« abc » consomme l'indice 0, « 2203 » est en 1, 2201.9 → 2201 en 2")
        .containsEntry(DONE, 1)
        .containsEntry(TODO, 2);
  }

  @Test
  @DisplayName(
      "SC-LIST-011 — E22 : ids non tableau → 400 Le champ \"ids\" doit être un tableau., aucune écriture")
  void nonArrayIdsIsRefused() {
    assertNoWrites(() -> {
      String message = "Le champ \"ids\" doit être un tableau.";
      assertError(t2.reorderLists(owner(), BOARD, "{\"ids\":\"A\"}"), 400, message);
      assertError(t2.reorderLists(owner(), BOARD, "{\"ids\":2201}"), 400, message);
      assertError(t2.reorderLists(owner(), BOARD, "{\"ids\":true}"), 400, message);
    });
  }

  @Test
  @DisplayName("SC-LIST-011 — ids absent ou null : 200 sans changement")
  void absentIdsChangesNothing() {
    assertNoWrites(() -> {
      assertStatus(t2.reorderLists(owner(), BOARD, "{}"), 200);
      assertStatus(t2.reorderLists(owner(), BOARD, "{\"ids\":null}"), 200);
    });
  }

  @Test
  @DisplayName("SC-LIST-011 — U13 : JSON invalide ou corps non objet → 400 JSON invalide.")
  void invalidJsonIsRefused() {
    assertNoWrites(() -> {
      assertError(t2.reorderLists(owner(), BOARD, "{"), 400, "JSON invalide.");
      assertError(t2.reorderLists(owner(), BOARD, "[2201]"), 400, "JSON invalide.");
      assertError(t2.reorderLists(owner(), BOARD, "\"x\""), 400, "JSON invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — même ordre : aucun UPDATE de board_list (seules les listes dont la position change sont écrites)")
  void sameOrderWritesNothing() {
    SqlCounter.reset();
    assertStatus(t2.reorderLists(owner(), BOARD, List.of(TODO, DOING, DONE, BIG)), 200);
    assertThat(LotAPositions.listUpdates(SqlCounter.statements())).isZero();

    SqlCounter.reset();
    assertStatus(t2.reorderLists(owner(), BOARD, List.of(DOING, TODO, DONE, BIG)), 200);
    assertThat(LotAPositions.listUpdates(SqlCounter.statements()))
        .as("2201 et 2202 seulement")
        .isEqualTo(2);
  }

  @Test
  @DisplayName("SC-LIST-003 — aucune activité ni message d'outbox")
  void writesNoActivityNorMessage() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    assertStatus(t2.reorderLists(owner(), BOARD, List.of(BIG, DONE, DOING, TODO)), 200);

    assertThat(T2Sql.activityTotal()).isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).isEqualTo(messages);
  }

  @Test
  @DisplayName(
      "SC-LIST-003 / 008 — non-membre ou tableau inconnu : 404 Tableau introuvable., aucune écriture, accès avant le corps")
  void nonMemberIsRefused() {
    assertNoWrites(() -> {
      assertError(
          t2.reorderLists(nonMember(), BOARD, List.of(DONE, TODO)), 404, "Tableau introuvable.");
      assertError(t2.reorderLists(nonMember(), BOARD, "{"), 404, "Tableau introuvable.");
      assertError(
          t2.reorderLists(owner(), T2Fixture.BOARD_B, List.of(T2Fixture.LIST_B_OPEN)),
          404,
          "Tableau introuvable.");
    });
  }

  @Test
  @DisplayName("SC-LIST-003 — tout membre peut réordonner (member, jeton Symfony)")
  void anyMemberCanReorder() {
    JsonNode r = json(t2.reorderLists(member(), BOARD, T2Requests.body("ids", List.of(BIG, TODO))));
    assertThat(r.get("ok").asBoolean()).isTrue();
    assertThat(T2Sql.listPositions(BOARD)).containsEntry(BIG, 0).containsEntry(TODO, 1);
  }
}
