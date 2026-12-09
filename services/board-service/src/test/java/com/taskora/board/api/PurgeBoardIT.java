package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-006 — {@code DELETE /api/trash/boards/{id}} : propriétaire seulement, tableau lui-même
 * dans la corbeille ; le tableau emporte ses listes, ses cartes (E30), ses membres et toutes les
 * lignes liées ; {@code BoardPurged} compte listes et cartes.
 */
class PurgeBoardIT extends T5ApiTestBase {
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String NOT_IN_TRASH = "Ce tableau n’est pas dans la corbeille.";
  private static final String OWNER_ONLY =
      "Seul le propriétaire du tableau peut le restaurer ou le supprimer.";

  @Test
  @DisplayName("SC-TRASH-006 — le propriétaire purge un tableau de la corbeille : 204 sans corps")
  void ownerPurges() {
    Response r = t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED);
    assertStatus(r, 204);
    assertThat(r.getBody().asString()).isEmpty();
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — le tableau emporte listes, cartes (vivante et dans la corbeille), membres et pièces jointes")
  void takesEverything() {
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    assertThat(exists("board_list", T5Fixture.LIST_OF_TRASHED_BOARD)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_BOARD)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_TRASHED_IN_TRASHED_BOARD)).isFalse();
    assertThat(count("SELECT COUNT(*) FROM taskora.board_member WHERE board_id = ?", 52103))
        .isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id IN (52308, 52309)"))
        .isZero();
    // les autres tableaux ne bougent pas
    assertThat(exists("board", T5Fixture.BOARD)).isTrue();
    assertThat(exists("board", T5Fixture.BOARD_TRASHED_2)).isTrue();
    assertThat(exists("board", T5Fixture.BOARD_B)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — E30 : un tableau emporte aussi ses listes et ses cartes déjà dans la corbeille")
  void takesTrashedContent() {
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED_2), 204);
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED_IN_TRASHED_BOARD)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_IN_TRASHED_BOARD_2)).isFalse();
    assertThat(storageKeys()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — clés de toutes les cartes du tableau publiées en un message, dans l'ordre des pièces jointes")
  void keysPublished() {
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    assertThat(storageKeys()).hasSize(2);
    assertThat(storageMessages()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — événement BoardPurged HELD : listCount 1, cardCount 2, trigger user, aucune activité ni notification")
  void boardPurgedEvent() {
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    List<Map<String, Object>> events = heldEvents("BoardPurged");
    assertThat(events).hasSize(1);
    JsonNode p = payload(events.getFirst());
    assertThat(p.get("version").asInt()).isEqualTo(1);
    assertThat(p.get("boardId").asInt()).isEqualTo(T5Fixture.BOARD_TRASHED);
    assertThat(p.get("actorId").asInt()).isEqualTo(Fixture.ALICE);
    assertThat(p.get("listCount").asInt()).isEqualTo(1);
    assertThat(p.get("cardCount").asInt()).isEqualTo(2);
    assertThat(p.get("trigger").asText()).isEqualTo("user");
    assertThat(outbox("symfony-notifications")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — un admin du tableau reçoit 403 « Seul le propriétaire… », rien n'est supprimé ni écrit")
  void adminForbidden() {
    assertError(t5.purgeBoard(bruno(), T5Fixture.BOARD_TRASHED), 403, OWNER_ONLY);
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isTrue();
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_BOARD)).isTrue();
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-006 — un membre simple reçoit 403 « Seul le propriétaire… »")
  void memberForbidden() {
    assertError(t5.purgeBoard(carla(), T5Fixture.BOARD_TRASHED), 403, OWNER_ONLY);
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-006 — tableau vivant : 404 « Ce tableau n’est pas dans la corbeille. »")
  void liveBoard() {
    assertError(t5.purgeBoard(alice(), T5Fixture.BOARD), 404, NOT_IN_TRASH);
    assertThat(exists("board", T5Fixture.BOARD)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — tableau absent, tableau d'un autre propriétaire et non-membre : 404 indiscernables")
  void indistinguishable() {
    Response missing = t5.purgeBoard(alice(), 999999);
    assertError(missing, 404, NOT_IN_TRASH);
    assertIndistinguishable(missing, t5.purgeBoard(nadia(), T5Fixture.BOARD_TRASHED), "non-membre");
    assertIndistinguishable(
        missing, t5.purgeBoard(eve(), T5Fixture.BOARD_TRASHED), "propriétaire d'un autre tableau");
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isTrue();
  }

  @ParameterizedTest(name = "[{index}] id {0}")
  @ValueSource(strings = {"abc", "1.5", "1e3", "0x10"})
  @DisplayName("SC-TRASH-006 — E12 : identifiant non entier → 404 « Ressource introuvable. »")
  void nonIntegerId(String id) {
    assertError(t5.purgeBoard(alice(), id), 404, NOT_FOUND);
  }

  @Test
  @DisplayName("SC-TRASH-006 — sans jeton : 401")
  void anonymous() {
    assertStatus(t5.purgeBoard(null, T5Fixture.BOARD_TRASHED), 401);
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-006 — seconde purge du même tableau : 404, un seul événement")
  void secondCall() {
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    assertError(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 404, NOT_IN_TRASH);
    assertThat(heldEvents("BoardPurged")).hasSize(1);
  }
}
