package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-LIST-007 — liste dans la corbeille, ou liste d'un tableau dans la corbeille : 404 partout,
 * aucune écriture. Liste 2206 : dans la corbeille ; liste 207 : tableau d'Alice dans la corbeille
 * (103). Un non-membre ne distingue pas ces cas d'une liste inexistante.
 */
class TrashedListIT extends LotATestBase {
  private static final String IN_TRASH = "Cet élément est dans la corbeille.";

  /** Les routes d'une liste (PATCH, DELETE, GET cartes, POST cartes, archive, restore). */
  private Map<String, BiFunction<String, Integer, Response>> listRoutes() {
    Map<String, BiFunction<String, Integer, Response>> routes = new LinkedHashMap<>();
    routes.put("PATCH /lists/{id}", (t, id) -> t2.updateList(t, id, "{\"title\":\"x\"}"));
    routes.put("DELETE /lists/{id}", (t, id) -> t2.trashList(t, id));
    routes.put("GET /lists/{id}/cards", (t, id) -> t2.listCards(t, id));
    routes.put(
        "POST /lists/{id}/cards", (t, id) -> t2.createCard(t, id, T2Requests.body("title", "x")));
    routes.put("POST /lists/{id}/archive", (t, id) -> t2.archiveList(t, id));
    routes.put("POST /lists/{id}/restore", (t, id) -> t2.restoreArchivedList(t, id));
    return routes;
  }

  @Test
  @DisplayName(
      "SC-LIST-007 — liste dans la corbeille : PATCH, DELETE, GET cartes, POST cartes, archive, restore → 404 Cet élément est dans la corbeille., aucune écriture")
  void trashedListIsNotFoundEverywhere() {
    assertNoWrites(() ->
        listRoutes()
            .forEach((name, call) -> {
              Response r = call.apply(owner(), T2Fixture.LIST_TRASHED);
              assertThat(r.statusCode()).as("%s ; corps = %s", name, r.asString()).isEqualTo(404);
              assertError(r, 404, IN_TRASH);
            }));
  }

  @Test
  @DisplayName(
      "SC-LIST-007 — liste d'un tableau dans la corbeille : mêmes routes → 404 Cet élément est dans la corbeille. pour le propriétaire, aucune écriture")
  void listOfTrashedBoardIsNotFoundEverywhere() {
    assertNoWrites(() ->
        listRoutes()
            .forEach((name, call) ->
                assertError(call.apply(owner(), T2Fixture.TRASHED_BOARD_LIST), 404, IN_TRASH)));
  }

  @Test
  @DisplayName(
      "SC-LIST-007 / 008 — un non-membre ne distingue pas une liste dans la corbeille d'une liste inexistante : 404 Ressource introuvable. identique")
  void nonMemberLearnsNothingAboutTrashedLists() {
    listRoutes()
        .forEach((name, call) -> {
          assertError(call.apply(owner(), T2Fixture.LIST_TRASHED), 404, IN_TRASH); // témoin
          Response trashed = call.apply(nonMember(), T2Fixture.LIST_TRASHED);
          Response missing = call.apply(nonMember(), 99_999);
          assertError(trashed, 404, "Ressource introuvable.");
          assertIndistinguishable(trashed, missing, name + " : corbeille ≡ inexistante");
          assertIndistinguishable(
              call.apply(nonMember(), T2Fixture.TRASHED_BOARD_LIST),
              missing,
              name + " : tableau dans la corbeille ≡ inexistante");
        });
  }

  @Test
  @DisplayName(
      "SC-LIST-007 — un membre d'un autre tableau reçoit lui aussi 404 Ressource introuvable. sur la liste dans la corbeille d'Alice")
  void memberOfAnotherBoardLearnsNothing() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertError(t2.updateList(owner(), T2Fixture.LIST_TRASHED, "{\"title\":\"x\"}"), 404, IN_TRASH);
    assertNoWrites(() ->
        listRoutes()
            .forEach((name, call) ->
                assertError(
                    call.apply(dora(), T2Fixture.LIST_TRASHED), 404, "Ressource introuvable.")));
  }
}
