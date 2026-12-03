package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-ARCHIVE-001, 002, 003, 004, 007 (écriture) — {@code POST /api/cards/{id}/archive}, {@code POST
 * /api/cards/{id}/restore}, déplacement d'une carte archivée, lecture d'une carte archivée. Liste «
 * À faire » (2201) : A=3001, B=3002, C=3003, D=3004, E=3005 ; 3006 et 3007 archivées ; liste
 * archivée 2205 (cartes 3310, 3311 ouvertes, 3312 archivée).
 */
@Import(SqlCounter.class)
class ArchiveCardIT extends LotATestBase {
  private static final int TODO = T2Fixture.LIST_TODO;
  private static final int B = 3002;
  private static final String LIST_DATA_TODO = "{\"list\":\"\\u00c0 faire\"}";

  private JsonNode archivedPage() {
    return json(t2.archivedCards(owner(), T2Fixture.BOARD, Map.of()));
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 — archiver B dans A,B,C,D,E : 200 fiche archivée (position -1, archivedAt Paris), A=0 C=1 D=2 E=3, activité archived (data [])")
  void archivesACard() {
    Response r = t2.archiveCard(owner(), B);

    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("id").asInt()).isEqualTo(B);
    assertThat(card.get("position").asInt()).isEqualTo(-1);
    assertAtom(card.get("archivedAt"), "2026-11-27T11:00:00+01:00");
    assertThat(card.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(card.get("listArchived").asBoolean()).isFalse();
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(3001, 3003, 3004, 3005);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3);
    assertThat(T2Sql.cardPosition(B)).isEqualTo(-1);

    Map<String, Object> archived = T2Sql.activities(B).getFirst();
    assertThat(archived.get("type")).isEqualTo("archived");
    assertThat(archived.get("actor_id")).isEqualTo(Fixture.ALICE);
    assertThat(T2Sql.activityData(((Number) archived.get("id")).intValue())).isEqualTo("[]");
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 — B disparaît de la colonne, du cardCount et apparaît dans GET /archived (en premier : la plus récemment archivée)")
  void archivedCardLeavesTheColumnAndJoinsTheArchives() {
    assertStatus(t2.archiveCard(owner(), B), 200);

    JsonNode page = json(t2.listCards(owner(), TODO));
    assertThat(LotAPositions.ids(page.get("items"))).containsExactly(3001, 3003, 3004, 3005);
    assertThat(page.get("total").asInt()).isEqualTo(4);
    JsonNode shell = json(get(owner(), "/api/boards/" + T2Fixture.BOARD)).get("lists");
    assertThat(LotAPositions.byId(shell, TODO).get("cardCount").asInt()).isEqualTo(4);
    JsonNode archives = archivedPage();
    assertThat(LotAPositions.ids(archives.get("items")).getFirst()).isEqualTo(B);
    assertThat(archives.get("items").get(0).get("listTitle").asString()).isEqualTo("À faire");
    assertThat(archives.get("total").asInt()).isEqualTo(4);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 — les cartes des autres listes ne bougent pas ; une seule liste est décalée")
  void otherListsAreUntouched() {
    List<Integer> doing = T2Sql.openPositions(T2Fixture.LIST_FILTERS);

    assertStatus(t2.archiveCard(owner(), B), 200);

    assertThat(T2Sql.openPositions(T2Fixture.LIST_FILTERS)).isEqualTo(doing);
    assertThat(T2Sql.cardPosition(T2Fixture.CARD_ARCHIVED_1)).isEqualTo(-1);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 — le resserrement est un UPDATE groupé : ≤ 2 UPDATE de card pour archiver la première de 28 cartes")
  void closesTheGapWithOneGroupedUpdate() {
    SqlCounter.reset();

    assertStatus(t2.archiveCard(owner(), T2Fixture.F_TITLE_PAIEMENT), 200);

    assertThat(LotAPositions.cardUpdates(SqlCounter.statements()))
        .as("archivage + décalage groupé : %s", SqlCounter.statements())
        .isLessThanOrEqualTo(2);
    assertThat(T2Sql.openPositionsContiguous(T2Fixture.LIST_FILTERS)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-002 — carte déjà archivée : 200, archivedAt d'origine, aucune nouvelle activité, aucune position modifiée (E7)")
  void archivingTwiceChangesNothing() {
    long activities = T2Sql.activityTotal();

    assertNoWrites(() -> {
      Response r = t2.archiveCard(owner(), T2Fixture.CARD_ARCHIVED_1);
      assertStatus(r, 200);
      assertAtom(json(r).get("archivedAt"), "2026-11-10T08:00:00+01:00");
      assertThat(json(r).get("position").asInt()).isEqualTo(-1);
    });
    assertThat(T2Sql.activityTotal()).isEqualTo(activities);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-003 — archiver puis restaurer B (liste de 4 cartes ouvertes) : B revient en position 4, activité unarchived {list}")
  void restoresAtTheBottom() {
    assertStatus(t2.archiveCard(owner(), B), 200);

    Response r = t2.restoreArchivedCard(admin(), B);

    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("position").asInt()).isEqualTo(4);
    assertThat(card.get("archivedAt").isNull()).isTrue();
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(3001, 3003, 3004, 3005, B);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3, 4);
    assertThat(T2Sql.activityTypes(B).subList(0, 2)).containsExactly("unarchived", "archived");
    Map<String, Object> unarchived = T2Sql.activities(B).getFirst();
    assertThat(unarchived.get("actor_id")).isEqualTo(Fixture.BRUNO);
    assertThat(T2Sql.activityData(((Number) unarchived.get("id")).intValue()))
        .isEqualTo(LIST_DATA_TODO);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-003 — carte archivée du jeu (liste de 5 cartes ouvertes) : restaurée en position 5, visible de nouveau dans la colonne, absente des archives")
  void restoresAFixtureArchivedCard() {
    Response r = t2.restoreArchivedCard(owner(), T2Fixture.CARD_ARCHIVED_1);

    assertStatus(r, 200);
    assertThat(json(r).get("position").asInt()).isEqualTo(5);
    assertThat(T2Sql.openCardIds(TODO)).endsWith(T2Fixture.CARD_ARCHIVED_1);
    assertThat(LotAPositions.ids(archivedPage().get("items")))
        .doesNotContain(T2Fixture.CARD_ARCHIVED_1);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-003 — liste archivée : 400 La liste « Liste archivée » est archivée : restaurez-la d’abord., aucune écriture")
  void cannotRestoreIntoAnArchivedList() {
    assertNoWrites(() ->
        assertError(
            t2.restoreArchivedCard(owner(), T2Fixture.CARD_ARCHIVED_IN_ARCHIVED_LIST),
            400,
            "La liste « Liste archivée » est archivée : restaurez-la d’abord."));
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-003 / 007 — carte non archivée : restauration répétée → 200 sans changement (E7), aucune écriture")
  void restoringAnOpenCardChangesNothing() {
    assertNoWrites(() -> {
      Response r = t2.restoreArchivedCard(owner(), 3001);
      assertStatus(r, 200);
      assertThat(json(r).get("position").asInt()).isZero();
    });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-004 — carte archivée : POST /move → 400 Restaurez la carte avant de la déplacer., aucune écriture")
  void archivedCardCannotBeMoved() {
    assertNoWrites(() ->
        assertError(
            t2.moveCard(owner(), T2Fixture.CARD_ARCHIVED_1, T2Fixture.LIST_FILTERS, 0),
            400,
            "Restaurez la carte avant de la déplacer."));
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-004 — la carte archivée est refusée avant l'analyse du corps (JSON invalide ou liste inconnue ne changent pas le message)")
  void archivedCheckComesBeforeTheBody() {
    assertNoWrites(() -> {
      String message = "Restaurez la carte avant de la déplacer.";
      assertError(t2.moveCard(owner(), T2Fixture.CARD_ARCHIVED_1, "{"), 400, message);
      assertError(t2.moveCard(owner(), T2Fixture.CARD_ARCHIVED_1, 99_999, 0), 400, message);
    });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-007 — ouvrir une carte archivée : GET /api/cards/{id} → 200 avec archivedAt et position -1 ; dans une liste archivée, listArchived vrai")
  void anArchivedCardIsReadable() {
    JsonNode card = json(t2.getCard(owner(), T2Fixture.CARD_ARCHIVED_1));
    assertThat(card.get("archivedAt").isNull()).isFalse();
    assertThat(card.get("position").asInt()).isEqualTo(-1);
    assertThat(card.get("listArchived").asBoolean()).isFalse();

    JsonNode inArchivedList = json(t2.getCard(owner(), T2Fixture.CARD_ARCHIVED_IN_ARCHIVED_LIST));
    assertThat(inArchivedList.get("listArchived").asBoolean()).isTrue();
    assertThat(inArchivedList.get("listTitle").asString()).isEqualTo("Liste archivée");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 / 003 — carte dans la corbeille : archiver et restaurer → 404 Cet élément est dans la corbeille., aucune écriture")
  void trashedCardIsNotFound() {
    assertNoWrites(() -> {
      assertError(
          t2.archiveCard(owner(), T2Fixture.CARD_TRASHED),
          404,
          "Cet élément est dans la corbeille.");
      assertError(
          t2.restoreArchivedCard(owner(), T2Fixture.CARD_TRASHED),
          404,
          "Cet élément est dans la corbeille.");
    });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 / 003 / 030 — non-membre ou carte d'un autre tableau : 404 Ressource introuvable., aucune écriture")
  void nonMemberIsRefused() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.archiveCard(owner(), 3005), 200);
    assertNoWrites(() -> {
      assertError(t2.archiveCard(nonMember(), B), 404, "Ressource introuvable.");
      assertError(
          t2.restoreArchivedCard(nonMember(), T2Fixture.CARD_ARCHIVED_1),
          404,
          "Ressource introuvable.");
      assertError(t2.archiveCard(owner(), T2Fixture.CARD_B_1), 404, "Ressource introuvable.");
      assertError(t2.archiveCard(owner(), 99_999), 404, "Ressource introuvable.");
    });
  }
}
