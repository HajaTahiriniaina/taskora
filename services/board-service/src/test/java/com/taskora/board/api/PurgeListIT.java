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
 * SC-TRASH-005 (listes) et E30 — {@code DELETE /api/trash/lists/{id}} : la liste et toutes ses
 * cartes (vivantes, archivées, individuellement dans la corbeille) disparaissent, leurs clés de
 * stockage sont publiées, {@code ListPurged} est écrit avec le nombre de cartes emportées.
 */
class PurgeListIT extends T5ApiTestBase {
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";
  private static final String BOARD_IN_TRASH = "Ce tableau est dans la corbeille.";
  private static final String FORBIDDEN =
      "Seuls les administrateurs du tableau peuvent supprimer définitivement.";

  @Test
  @DisplayName(
      "SC-TRASH-005 — l'owner purge une liste de la corbeille : 204 sans corps, liste supprimée")
  void ownerPurges() {
    Response r = t5.purgeList(alice(), T5Fixture.LIST_TRASHED);
    assertStatus(r, 204);
    assertThat(r.getBody().asString()).isEmpty();
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isFalse();
  }

  @Test
  @DisplayName("SC-TRASH-005 — un admin purge une liste de la corbeille : 204")
  void adminPurges() {
    assertStatus(t5.purgeList(bruno(), T5Fixture.LIST_TRASHED), 204);
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — E30 : la liste emporte ses cartes vivante, archivée et dans la corbeille ; les cartes des autres listes restent")
  void takesAllCards() {
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_LIST)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_ARCHIVED_IN_TRASHED_LIST)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_TRASHED_IN_TRASHED_LIST)).isFalse();
    assertThat(cardExists(T5Fixture.CARD_LIVE)).isTrue();
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(exists("board_list", T5Fixture.LIST_OPEN)).isTrue();
    assertThat(
            count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id IN (52305, 52306, 52307)"))
        .isZero();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — les clés des trois cartes sont publiées dans l'ordre des pièces jointes")
  void keysOfAllCards() {
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys())
        .containsExactly(
            T5Fixture.KEY_LIST_LIVE, T5Fixture.KEY_LIST_ARCHIVED, T5Fixture.KEY_LIST_TRASHED);
    assertThat(storageMessages()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — événement ListPurged HELD : listId, cardCount 3, trigger user, actorId de l'appelant")
  void listPurgedEvent() {
    assertStatus(t5.purgeList(bruno(), T5Fixture.LIST_TRASHED), 204);
    List<Map<String, Object>> events = heldEvents("ListPurged");
    assertThat(events).hasSize(1);
    JsonNode p = payload(events.getFirst());
    assertThat(p.get("version").asInt()).isEqualTo(1);
    assertThat(p.get("boardId").asInt()).isEqualTo(T5Fixture.BOARD);
    assertThat(p.get("actorId").asInt()).isEqualTo(Fixture.BRUNO);
    assertThat(p.get("listId").asInt()).isEqualTo(T5Fixture.LIST_TRASHED);
    assertThat(p.get("cardCount").asInt()).isEqualTo(3);
    assertThat(p.get("trigger").asText()).isEqualTo("user");
    assertThat(heldEvents("CardPurged")).as("pas d'événement par carte emportée").isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-005 — un membre simple reçoit 403, rien n'est supprimé ni écrit")
  void memberForbidden() {
    assertError(t5.purgeList(carla(), T5Fixture.LIST_TRASHED), 403, FORBIDDEN);
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isTrue();
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_LIST)).isTrue();
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-005 — liste vivante : 404 « pas dans la corbeille »")
  void liveList() {
    assertError(t5.purgeList(alice(), T5Fixture.LIST_OPEN), 404, NOT_IN_TRASH);
    assertThat(exists("board_list", T5Fixture.LIST_OPEN)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — liste vivante d'un tableau dans la corbeille : « pas dans la corbeille » passe avant « tableau dans la corbeille »")
  void liveListOfTrashedBoard() {
    assertError(t5.purgeList(alice(), T5Fixture.LIST_OF_TRASHED_BOARD), 404, NOT_IN_TRASH);
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — liste dans la corbeille d'un tableau dans la corbeille : 404 « Ce tableau est dans la corbeille. »")
  void trashedListOfTrashedBoard() {
    assertError(
        t5.purgeList(alice(), T5Fixture.LIST_TRASHED_IN_TRASHED_BOARD), 404, BOARD_IN_TRASH);
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED_IN_TRASHED_BOARD)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — liste absente, liste d'un autre tableau et non-membre : 404 indiscernables")
  void indistinguishable() {
    Response missing = t5.purgeList(alice(), 999999);
    assertError(missing, 404, NOT_IN_TRASH);
    assertIndistinguishable(missing, t5.purgeList(nadia(), T5Fixture.LIST_TRASHED), "non-membre");
    assertIndistinguishable(
        missing, t5.purgeList(eve(), T5Fixture.LIST_TRASHED), "propriétaire d'un autre tableau");
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isTrue();
  }

  @ParameterizedTest(name = "[{index}] id {0}")
  @ValueSource(strings = {"abc", "1.5", "1e3", "0x10"})
  @DisplayName("SC-TRASH-005 — E12 : identifiant non entier → 404 « Ressource introuvable. »")
  void nonIntegerId(String id) {
    assertError(t5.purgeList(alice(), id), 404, NOT_FOUND);
  }

  @Test
  @DisplayName("SC-TRASH-005 — sans jeton : 401")
  void anonymous() {
    assertStatus(t5.purgeList(null, T5Fixture.LIST_TRASHED), 401);
    assertThat(exists("board_list", T5Fixture.LIST_TRASHED)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-005 — seconde purge de la même liste : 404, un seul événement")
  void secondCall() {
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertError(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 404, NOT_IN_TRASH);
    assertThat(heldEvents("ListPurged")).hasSize(1);
  }
}
