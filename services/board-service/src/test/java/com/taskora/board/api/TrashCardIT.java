package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-001, SC-TRASH-003 (cartes) — {@code DELETE /api/cards/{id}} et {@code POST
 * /api/trash/cards/{id}/restore}. Liste « À faire » (2201) : A=3001, B=3002, C=3003, D=3004, E=3005
 * ; 3006 et 3007 archivées ; 3008 dans la corbeille ; 3009 archivée puis dans la corbeille.
 */
@Import(SqlCounter.class)
class TrashCardIT extends LotATestBase {
  private static final int TODO = T2Fixture.LIST_TODO;
  private static final int B = 3002;
  private static final String IN_TRASH = "Cet élément est dans la corbeille.";
  private static final String NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";

  private JsonNode trashedEntry(int cardId) {
    JsonNode trash = json(t2.trash(owner(), T2Fixture.BOARD));
    return LotAPositions.byId(trash.get("cards"), cardId);
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — supprimer B dans A,B,C,D,E : 204 sans corps, A=0 C=1 D=2 E=3, B en position -1 avec deleted_at (Paris) et deleted_by, aucune activité ni message")
  void trashesACard() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    Response r = t2.trashCard(owner(), B);

    assertStatus(r, 204);
    assertThat(r.asString()).isEmpty();
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(3001, 3003, 3004, 3005);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3);
    Map<String, Object> row =
        query(
                "SELECT position, deleted_at, deleted_by_id, archived_at FROM taskora.card WHERE id = ?",
                B)
            .getFirst();
    assertThat(row.get("position")).isEqualTo(-1);
    assertThat(String.valueOf(row.get("deleted_at"))).isEqualTo("2026-11-27T11:00");
    assertThat(row.get("deleted_by_id")).isEqualTo(Fixture.ALICE);
    assertThat(row.get("archived_at")).isNull();
    assertThat(T2Sql.activityTotal()).as("aucune activité (comme Symfony)").isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).isEqualTo(messages);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — GET /api/cards/B → 404 Cet élément est dans la corbeille. ; B est listée dans GET /boards/{id}/trash avec deletedBy = son nom et purgeAt = deletedAt + 30 jours")
  void trashedCardIsHiddenAndListedInTheTrash() {
    assertStatus(t2.trashCard(owner(), B), 204);

    assertError(t2.getCard(owner(), B), 404, IN_TRASH);
    JsonNode trash = json(t2.trash(owner(), T2Fixture.BOARD));
    assertThat(trash.get("retentionDays").asInt()).isEqualTo(30);
    JsonNode entry = LotAPositions.byId(trash.get("cards"), B);
    assertThat(entry.get("number").asInt()).isEqualTo(2);
    assertThat(entry.get("title").asString()).isEqualTo("Carte T2-B");
    assertThat(entry.get("listId").asInt()).isEqualTo(TODO);
    assertThat(entry.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(entry.get("listDeleted").asBoolean()).isFalse();
    assertThat(entry.get("archived").asBoolean()).isFalse();
    assertThat(entry.get("deletedBy").asString()).isEqualTo("Alice Martin");
    assertAtom(entry.get("deletedAt"), "2026-11-27T11:00:00+01:00");
    assertAtom(entry.get("purgeAt"), "2026-12-27T11:00:00+01:00");
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — purgeAt = 30 jours calendaires en heure de Paris : le 10/03/2027 à 11 h (+01:00) donne le 09/04/2027 à 11 h (+02:00, changement d'heure)")
  void purgeDateFollowsTheParisWallClock() {
    CLOCK.set(Instant.parse("2027-03-10T10:00:00Z"));
    assertStatus(t2.trashCard(owner(), B), 204);

    JsonNode entry = trashedEntry(B);

    assertAtom(entry.get("deletedAt"), "2027-03-10T11:00:00+01:00");
    assertAtom(entry.get("purgeAt"), "2027-04-09T11:00:00+02:00");
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — carte archivée supprimée : aucune position décalée ; sa restauration la renvoie dans les archives (position -1)")
  void archivedCardGoesBackToTheArchives() {
    assertNoPositionChange(
        () -> assertStatus(t2.trashCard(owner(), T2Fixture.CARD_ARCHIVED_1), 204));
    assertThat(trashedEntry(T2Fixture.CARD_ARCHIVED_1).get("archived").asBoolean()).isTrue();
    assertError(t2.getCard(owner(), T2Fixture.CARD_ARCHIVED_1), 404, IN_TRASH);

    Response r = t2.restoreTrashedCard(owner(), T2Fixture.CARD_ARCHIVED_1);

    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("position").asInt()).isEqualTo(-1);
    assertThat(card.get("archivedAt").isNull()).isFalse();
    assertThat(
            LotAPositions.ids(
                json(t2.archivedCards(owner(), T2Fixture.BOARD, Map.of())).get("items")))
        .contains(T2Fixture.CARD_ARCHIVED_1);
    assertThat(T2Sql.openCardIds(TODO)).isEqualTo(T2Fixture.TODO_OPEN);
    assertInvariantsExceptBigList();
  }

  private void assertNoPositionChange(Runnable action) {
    java.util.List<Integer> before = T2Sql.openPositions(TODO);
    action.run();
    assertThat(T2Sql.openPositions(TODO)).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — supprimer deux fois : 404 Cet élément est dans la corbeille., rien ne change")
  void trashingTwiceIsNotFound() {
    assertStatus(t2.trashCard(owner(), B), 204);

    assertNoWrites(() -> assertError(t2.trashCard(owner(), B), 404, IN_TRASH));
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 / 030 — non-membre, carte d'un autre tableau ou inexistante : 404 Ressource introuvable., aucune écriture")
  void trashByANonMemberIsRefused() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.trashCard(owner(), 3005), 204);
    assertNoWrites(() -> {
      assertError(t2.trashCard(nonMember(), B), 404, "Ressource introuvable.");
      assertError(t2.trashCard(owner(), T2Fixture.CARD_B_1), 404, "Ressource introuvable.");
      assertError(t2.trashCard(owner(), 99_999), 404, "Ressource introuvable.");
    });
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 / SC-CARD-033 — le resserrement après suppression est un UPDATE groupé : ≤ 2 UPDATE de card pour la première de 28 cartes")
  void closesTheGapWithOneGroupedUpdate() {
    SqlCounter.reset();

    assertStatus(t2.trashCard(owner(), T2Fixture.F_TITLE_PAIEMENT), 204);

    assertThat(LotAPositions.cardUpdates(SqlCounter.statements()))
        .as("suppression + décalage groupé : %s", SqlCounter.statements())
        .isLessThanOrEqualTo(2);
    assertThat(T2Sql.openPositionsContiguous(T2Fixture.LIST_FILTERS)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — restaurer une carte de la corbeille dans une liste ouverte de 5 cartes : 200 fiche, position 5, activité restored {list}")
  void restoresAtTheBottom() {
    Response r = t2.restoreTrashedCard(admin(), T2Fixture.CARD_TRASHED);

    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("id").asInt()).isEqualTo(T2Fixture.CARD_TRASHED);
    assertThat(card.get("position").asInt()).isEqualTo(5);
    assertThat(card.get("archivedAt").isNull()).isTrue();
    assertThat(T2Sql.openCardIds(TODO)).endsWith(T2Fixture.CARD_TRASHED);
    assertThat(T2Sql.openPositionsContiguous(TODO)).isTrue();
    assertThat(scalar("SELECT deleted_at FROM taskora.card WHERE id = ?", T2Fixture.CARD_TRASHED))
        .isNull();
    assertThat(
            scalar("SELECT deleted_by_id FROM taskora.card WHERE id = ?", T2Fixture.CARD_TRASHED))
        .isNull();
    Map<String, Object> restored = T2Sql.activities(T2Fixture.CARD_TRASHED).getFirst();
    assertThat(restored.get("type")).isEqualTo("restored");
    assertThat(restored.get("actor_id")).isEqualTo(Fixture.BRUNO);
    assertThat(T2Sql.activityData(((Number) restored.get("id")).intValue()))
        .isEqualTo("{\"list\":\"\\u00c0 faire\"}");
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — carte archivée puis supprimée : restaurée, elle reste aux archives (position -1, V2), activité restored")
  void archivedAndTrashedCardStaysArchived() {
    Response r = t2.restoreTrashedCard(owner(), T2Fixture.CARD_ARCHIVED_AND_TRASHED);

    assertStatus(r, 200);
    assertThat(json(r).get("position").asInt()).isEqualTo(-1);
    assertThat(json(r).get("archivedAt").isNull()).isFalse();
    assertThat(T2Sql.cardPosition(T2Fixture.CARD_ARCHIVED_AND_TRASHED)).isEqualTo(-1);
    assertThat(T2Sql.openCardIds(TODO)).isEqualTo(T2Fixture.TODO_OPEN);
    assertThat(T2Sql.activityTypes(T2Fixture.CARD_ARCHIVED_AND_TRASHED)).startsWith("restored");
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — liste dans la corbeille : 400 La liste « Liste dans la corbeille » est dans la corbeille : restaurez-la d’abord., aucune écriture")
  void cannotRestoreIntoATrashedList() {
    assertNoWrites(() ->
        assertError(
            t2.restoreTrashedCard(owner(), T2Fixture.CARD_TRASHED_BEFORE_LIST),
            400,
            "La liste « Liste dans la corbeille » est dans la corbeille : restaurez-la d’abord."));
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — carte hors corbeille, inexistante ou appelant non membre : 404 Cet élément n’est pas dans la corbeille. ; identifiant non numérique : 404 Ressource introuvable.")
  void notInTheTrash() {
    assertNoWrites(() -> {
      assertError(t2.restoreTrashedCard(owner(), 3001), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedCard(owner(), 99_999), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedCard(nonMember(), T2Fixture.CARD_TRASHED), 404, NOT_IN_TRASH);
      assertError(t2.restoreTrashedCard(owner(), "abc"), 404, "Ressource introuvable.");
    });
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — non-membre : indiscernable d'une carte inexistante (statut, corps, en-têtes)")
  void nonMemberCannotTellTheTrashContent() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.restoreTrashedCard(owner(), T2Fixture.CARD_ARCHIVED_AND_TRASHED), 200);
    assertIndistinguishable(
        t2.restoreTrashedCard(nonMember(), T2Fixture.CARD_TRASHED),
        t2.restoreTrashedCard(nonMember(), 99_999),
        "carte dans la corbeille ≡ inexistante");
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — restauration répétée : la seconde → 404 Cet élément n’est pas dans la corbeille.")
  void restoringTwiceIsNotFound() {
    assertStatus(t2.restoreTrashedCard(owner(), T2Fixture.CARD_TRASHED), 200);

    assertNoWrites(() ->
        assertError(t2.restoreTrashedCard(owner(), T2Fixture.CARD_TRASHED), 404, NOT_IN_TRASH));
  }

  @Test
  @DisplayName(
      "SC-TRASH-003 — supprimer puis restaurer B : B revient en bas (position 4), l'ordre des autres est conservé")
  void trashThenRestoreMovesToTheBottom() {
    assertStatus(t2.trashCard(owner(), B), 204);

    assertStatus(t2.restoreTrashedCard(owner(), B), 200);

    assertThat(T2Sql.openCardIds(TODO)).containsExactly(3001, 3003, 3004, 3005, B);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3, 4);
    assertThat(T2Sql.activityTypes(B).getFirst()).isEqualTo("restored");
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.card WHERE id = ?", B)).isOne();
  }
}
