package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-002, SC-TRASH-004 — {@code DELETE /api/lists/{id}} (corbeille d'une liste et de ses
 * cartes) et {@code POST /api/trash/lists/{id}/restore}. Liste « En cours » (2202, 28 cartes) ;
 * liste 2206 dans la corbeille (cartes 3320 à 3322 aux positions 0 à 2, 3323 supprimée avant sa
 * liste).
 */
class TrashListIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final int DOING = T2Fixture.LIST_FILTERS;
  private static final int TRASHED = T2Fixture.LIST_TRASHED;
  private static final int A_CARD = T2Fixture.F_TITLE_PAIEMENT;
  private static final String IN_TRASH = "Cet élément est dans la corbeille.";
  private static final String NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";

  /** Routes des cartes d'une liste (lecture, modification, déplacement, archivage, historique…). */
  private Map<String, Function<Integer, Response>> cardRoutes() {
    Map<String, Function<Integer, Response>> routes = new LinkedHashMap<>();
    routes.put("GET /cards/{id}", id -> t2.getCard(owner(), id));
    routes.put("PATCH /cards/{id}", id -> t2.updateCard(owner(), id, "{\"title\":\"x\"}"));
    routes.put("DELETE /cards/{id}", id -> t2.trashCard(owner(), id));
    routes.put("POST /cards/{id}/move", id -> t2.moveCard(owner(), id, T2Fixture.LIST_TODO, 0));
    routes.put("POST /cards/{id}/archive", id -> t2.archiveCard(owner(), id));
    routes.put("POST /cards/{id}/restore", id -> t2.restoreArchivedCard(owner(), id));
    routes.put("POST /cards/{id}/assignees", id -> t2.toggleAssignee(owner(), id, Fixture.CARLA));
    routes.put("GET /cards/{id}/activity", id -> t2.activity(owner(), id));
    return routes;
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — supprimer « En cours » (28 cartes) : 204 sans corps ; deleted_at (Paris) et deleted_by posés sur la liste seule ; positions de la liste et des cartes inchangées (V2)")
  void trashesAListWithItsCards() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    Response r = t2.trashList(owner(), DOING);

    assertStatus(r, 204);
    assertThat(r.asString()).isEmpty();
    Map<String, Object> row =
        query(
                "SELECT deleted_at, deleted_by_id, position FROM taskora.board_list WHERE id = ?",
                DOING)
            .getFirst();
    assertThat(String.valueOf(row.get("deleted_at"))).isEqualTo("2026-11-27T11:00");
    assertThat(row.get("deleted_by_id")).isEqualTo(Fixture.ALICE);
    assertThat(row.get("position")).isEqualTo(1);
    assertThat(T2Sql.openCardIds(DOING)).isEqualTo(T2Fixture.FILTER_CARDS);
    assertThat(T2Sql.openPositionsContiguous(DOING)).isTrue();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.card WHERE list_id = ? AND deleted_at IS NOT NULL",
                DOING))
        .as("les cartes ne sont pas marquées : la liste porte la suppression")
        .isZero();
    assertThat(T2Sql.activityTotal()).isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).isEqualTo(messages);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — la liste et ses 28 cartes répondent 404 Cet élément est dans la corbeille. sur toutes leurs routes ; aucune écriture")
  void cascadeIsNotFound() {
    assertStatus(t2.trashList(owner(), DOING), 204);

    assertNoWrites(() -> {
      cardRoutes().forEach((name, call) -> assertError(call.apply(A_CARD), 404, IN_TRASH));
      assertError(t2.listCards(owner(), DOING), 404, IN_TRASH);
      assertError(t2.createCard(owner(), DOING, T2Requests.body("title", "x")), 404, IN_TRASH);
    });
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — le tableau n'affiche plus la liste ; la corbeille l'affiche avec cardCount 28, deletedBy et purgeAt = +30 jours")
  void trashShowsTheList() {
    assertStatus(t2.trashList(owner(), DOING), 204);

    assertThat(LotAPositions.ids(json(get(owner(), "/api/boards/" + BOARD)).get("lists")))
        .doesNotContain(DOING);
    JsonNode trash = json(t2.trash(owner(), BOARD));
    JsonNode entry = LotAPositions.byId(trash.get("lists"), DOING);
    assertThat(entry.get("title").asString()).isEqualTo("En cours");
    assertThat(entry.get("cardCount").asInt()).isEqualTo(28);
    assertThat(entry.get("deletedBy").asString()).isEqualTo("Alice Martin");
    assertAtom(entry.get("deletedAt"), "2026-11-27T11:00:00+01:00");
    assertAtom(entry.get("purgeAt"), "2026-12-27T11:00:00+01:00");
    assertThat(LotAPositions.ids(trash.get("cards")))
        .as("les cartes d'une liste dans la corbeille ne sont pas listées une à une")
        .doesNotContainAnyElementsOf(T2Fixture.FILTER_CARDS);
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — supprimer deux fois : 404 Cet élément est dans la corbeille., rien ne change")
  void trashingTwiceIsNotFound() {
    assertStatus(t2.trashList(owner(), DOING), 204);

    assertNoWrites(() -> assertError(t2.trashList(owner(), DOING), 404, IN_TRASH));
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 / 008 — non-membre, liste d'un autre tableau ou inexistante : 404 Ressource introuvable., aucune écriture")
  void nonMemberIsRefused() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.trashList(owner(), T2Fixture.LIST_EMPTY), 204);
    assertNoWrites(() -> {
      assertError(t2.trashList(nonMember(), DOING), 404, "Ressource introuvable.");
      assertError(t2.trashList(owner(), T2Fixture.LIST_B_OPEN), 404, "Ressource introuvable.");
      assertError(t2.trashList(owner(), 99_999), 404, "Ressource introuvable.");
    });
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — restaurer la liste 2206 : 200 liste exacte, à droite des listes ouvertes (position 4), cartes de retour avec leurs positions 0 à 2")
  void restoresAList() {
    Response r = t2.restoreTrashedList(owner(), TRASHED);

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertThat(list.get("id").asInt()).isEqualTo(TRASHED);
    assertThat(list.get("title").asString()).isEqualTo("Liste dans la corbeille");
    assertThat(list.get("position").asInt()).isEqualTo(T2Fixture.NEXT_LIST_POSITION_ON_RESTORE);
    assertThat(list.get("archivedAt").isNull()).isTrue();
    assertThat(list.get("cardCount").asInt()).isEqualTo(3);
    assertThat(scalar("SELECT deleted_at FROM taskora.board_list WHERE id = ?", TRASHED)).isNull();
    assertThat(scalar("SELECT deleted_by_id FROM taskora.board_list WHERE id = ?", TRASHED))
        .isNull();
    assertThat(T2Sql.openCardIds(TRASHED)).isEqualTo(T2Fixture.TRASHED_LIST_CARDS);
    assertThat(T2Sql.openPositions(TRASHED)).containsExactly(0, 1, 2);
    assertThat(LotAPositions.ids(json(get(owner(), "/api/boards/" + BOARD)).get("lists")).getLast())
        .isEqualTo(TRASHED);
    assertThat(json(t2.getCard(owner(), 3320)).get("listTitle").asString())
        .isEqualTo("Liste dans la corbeille");
    assertThat(T2Sql.cardPosition(T2Fixture.CARD_TRASHED_BEFORE_LIST))
        .as("la carte supprimée avant sa liste reste dans la corbeille")
        .isEqualTo(-1);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName("SC-TRASH-004 — aucune activité ni message à la restauration d'une liste")
  void restoringAListWritesNoActivity() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    assertStatus(t2.restoreTrashedList(admin(), TRASHED), 200);

    assertThat(T2Sql.activityTotal()).isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).isEqualTo(messages);
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — une liste archivée puis supprimée revient dans les archives (archivedAt conservé, position inchangée), pas sur le tableau")
  void archivedThenTrashedListReturnsToTheArchives() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.board_list SET deleted_at = '2026-11-24 08:00:00', deleted_by_id = 1"
            + " WHERE id = ?",
        T2Fixture.LIST_ARCHIVED);

    Response r = t2.restoreTrashedList(owner(), T2Fixture.LIST_ARCHIVED);

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertAtom(list.get("archivedAt"), "2026-11-15T08:00:00+01:00");
    assertThat(list.get("position").asInt()).isEqualTo(4);
    assertThat(LotAPositions.ids(json(t2.archivedLists(owner(), BOARD))))
        .contains(T2Fixture.LIST_ARCHIVED);
    assertThat(T2Sql.openListIds(BOARD)).isEqualTo(T2Fixture.OPEN_LISTS);
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — liste hors corbeille, inexistante ou appelant non membre : 404 Cet élément n’est pas dans la corbeille. ; non-membre indiscernable d'une liste inexistante")
  void notInTheTrash() {
    assertNoWrites(() -> {
      assertError(t2.restoreTrashedList(owner(), T2Fixture.LIST_TODO), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedList(owner(), T2Fixture.LIST_ARCHIVED), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedList(owner(), 99_999), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedList(nonMember(), TRASHED), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedList(owner(), "abc"), 404, "Ressource introuvable.");
    });
    assertIndistinguishable(
        t2.restoreTrashedList(nonMember(), TRASHED),
        t2.restoreTrashedList(nonMember(), 99_999),
        "liste dans la corbeille ≡ inexistante");
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — restauration répétée : la seconde → 404 Cet élément n’est pas dans la corbeille.")
  void restoringTwiceIsNotFound() {
    assertStatus(t2.restoreTrashedList(owner(), TRASHED), 200);

    assertNoWrites(() -> assertError(t2.restoreTrashedList(owner(), TRASHED), 404, NOT_IN_TRASH));
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — supprimer puis restaurer « En cours » : la liste passe à droite (position 4), ses 28 cartes sont lisibles de nouveau dans leur ordre")
  void trashThenRestoreRoundTrip() {
    assertStatus(t2.trashList(owner(), DOING), 204);
    assertError(t2.getCard(owner(), A_CARD), 404, IN_TRASH);

    Response r = t2.restoreTrashedList(owner(), DOING);

    assertStatus(r, 200);
    assertThat(json(r).get("position").asInt()).isEqualTo(4);
    assertThat(json(r).get("cardCount").asInt()).isEqualTo(28);
    assertStatus(t2.getCard(owner(), A_CARD), 200);
    assertThat(LotAPositions.ids(json(t2.listCards(owner(), DOING)).get("items")))
        .hasSize(28)
        .startsWith(T2Fixture.FILTER_CARDS.getFirst());
    assertThat(List.copyOf(T2Sql.openCardIds(DOING))).isEqualTo(T2Fixture.FILTER_CARDS);
  }
}
