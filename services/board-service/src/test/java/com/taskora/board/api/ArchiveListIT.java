package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ARCHIVE-005 (et les routes de liste citées par SC-ARCHIVE-003/004 du contrat) — {@code POST
 * /api/lists/{id}/archive} et {@code POST /api/lists/{id}/restore}. Listes ouvertes du tableau T2 :
 * 2201 (0), 2202 (1, 28 cartes), 2203 (2), 2204 (3) ; archivée 2205 (position 4, cartes 3310 et
 * 3311 ouvertes).
 */
class ArchiveListIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final int DOING = T2Fixture.LIST_FILTERS;
  private static final int ARCHIVED = T2Fixture.LIST_ARCHIVED;

  private JsonNode shell() {
    return json(get(owner(), "/api/boards/" + BOARD));
  }

  private JsonNode archivedLists() {
    return json(t2.archivedLists(owner(), BOARD));
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — archiver « En cours » (28 cartes) : 200 liste exacte (archivedAt Paris, position conservée, cardCount 28), cartes et positions inchangées")
  void archivesAListWithItsCards() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    Response r = t2.archiveList(owner(), DOING);

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertThat(list.get("id").asInt()).isEqualTo(DOING);
    assertThat(list.get("title").asString()).isEqualTo("En cours");
    assertThat(list.get("position").asInt()).isEqualTo(1);
    assertThat(list.get("color").asString()).isEqualTo("#6366f1");
    assertAtom(list.get("archivedAt"), "2026-11-27T11:00:00+01:00");
    assertThat(list.get("cardCount").asInt()).isEqualTo(28);
    assertThat(T2Sql.openCardIds(DOING)).isEqualTo(T2Fixture.FILTER_CARDS);
    assertThat(T2Sql.openPositionsContiguous(DOING)).isTrue();
    assertThat(T2Sql.activityTotal()).isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).isEqualTo(messages);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — la liste archivée quitte le tableau, GET /archived-lists la contient avec cardCount 28, en premier (la plus récente)")
  void archivedListLeavesTheBoardAndJoinsTheArchives() {
    assertStatus(t2.archiveList(owner(), DOING), 200);

    assertThat(LotAPositions.ids(shell().get("lists")))
        .containsExactly(T2Fixture.LIST_TODO, T2Fixture.LIST_EMPTY, T2Fixture.LIST_BIG);
    JsonNode archives = archivedLists();
    assertThat(LotAPositions.ids(archives).getFirst()).isEqualTo(DOING);
    assertThat(LotAPositions.byId(archives, DOING).get("cardCount").asInt()).isEqualTo(28);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — archiver deux fois : archivedAt d'origine conservé, 200, aucune écriture (E7)")
  void archivingTwiceKeepsTheOriginalDate() {
    assertNoWrites(() -> {
      Response r = t2.archiveList(owner(), ARCHIVED);
      assertStatus(r, 200);
      assertAtom(json(r).get("archivedAt"), "2026-11-15T08:00:00+01:00");
      assertThat(json(r).get("cardCount").asInt()).isEqualTo(2);
    });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — restaurer : la liste revient à droite des listes ouvertes (position 4), avec ses 28 cartes dans leur ordre")
  void restoresAtTheRightOfTheOpenLists() {
    assertStatus(t2.archiveList(owner(), DOING), 200);

    Response r = t2.restoreArchivedList(owner(), DOING);

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertThat(list.get("position").asInt())
        .as("max(listes ouvertes restantes: 0, 2, 3) + 1")
        .isEqualTo(T2Fixture.NEXT_LIST_POSITION_ON_RESTORE);
    assertThat(list.get("archivedAt").isNull()).isTrue();
    assertThat(list.get("cardCount").asInt()).isEqualTo(28);
    assertThat(T2Sql.openCardIds(DOING)).isEqualTo(T2Fixture.FILTER_CARDS);
    assertThat(LotAPositions.ids(shell().get("lists")))
        .containsExactly(T2Fixture.LIST_TODO, T2Fixture.LIST_EMPTY, T2Fixture.LIST_BIG, DOING);
    assertThat(LotAPositions.ids(archivedLists())).doesNotContain(DOING);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — liste archivée du jeu restaurée : position max(listes ouvertes) + 1 = 4 (et non max(toutes) + 1), 2 cartes, archivedAt effacé")
  void restoresAFixtureArchivedList() {
    Response r = t2.restoreArchivedList(owner(), ARCHIVED);

    assertStatus(r, 200);
    assertThat(json(r).get("position").asInt()).isEqualTo(4);
    assertThat(json(r).get("cardCount").asInt()).isEqualTo(2);
    assertThat(scalar("SELECT archived_at FROM taskora.board_list WHERE id = ?", ARCHIVED))
        .isNull();
    assertThat(T2Sql.openListIds(BOARD).getLast()).isEqualTo(ARCHIVED);
    assertThat(T2Sql.openCardIds(ARCHIVED)).containsExactly(3310, 3311);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — restaurer une liste non archivée : 200 sans changement (E7), aucune écriture")
  void restoringAnOpenListChangesNothing() {
    assertNoWrites(() -> {
      Response r = t2.restoreArchivedList(owner(), DOING);
      assertStatus(r, 200);
      assertThat(json(r).get("position").asInt()).isEqualTo(1);
    });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — archiver puis restaurer deux listes de suite : positions 4 puis 5, sans doublon")
  void successiveRestoresStackToTheRight() {
    assertStatus(t2.archiveList(owner(), T2Fixture.LIST_TODO), 200);
    assertStatus(t2.archiveList(owner(), DOING), 200);

    assertThat(json(t2.restoreArchivedList(owner(), T2Fixture.LIST_TODO)).get("position").asInt())
        .isEqualTo(4);
    assertThat(json(t2.restoreArchivedList(owner(), DOING)).get("position").asInt()).isEqualTo(5);
    Map<Integer, Integer> positions = T2Sql.listPositions(BOARD);
    assertThat(List.of(positions.get(T2Fixture.LIST_EMPTY), positions.get(T2Fixture.LIST_BIG)))
        .containsExactly(2, 3);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — les cartes d'une liste archivée restent lisibles, listArchived vrai, position conservée")
  void cardsOfAnArchivedListStayReadable() {
    assertStatus(t2.archiveList(owner(), DOING), 200);

    JsonNode card = json(t2.getCard(owner(), T2Fixture.F_TITLE_PAIEMENT));
    assertThat(card.get("listArchived").asBoolean()).isTrue();
    assertThat(card.get("position").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — membre quelconque (member Symfony) archive et restaure ; non-membre ou autre tableau : 404 Ressource introuvable., aucune écriture")
  void accessRules() {
    assertStatus(t2.archiveList(member(), DOING), 200);
    assertStatus(t2.restoreArchivedList(member(), DOING), 200);

    assertNoWrites(() -> {
      assertError(t2.archiveList(nonMember(), DOING), 404, "Ressource introuvable.");
      assertError(t2.restoreArchivedList(nonMember(), ARCHIVED), 404, "Ressource introuvable.");
      assertError(t2.archiveList(owner(), T2Fixture.LIST_B_OPEN), 404, "Ressource introuvable.");
      assertError(t2.restoreArchivedList(owner(), 99_999), 404, "Ressource introuvable.");
    });
  }
}
