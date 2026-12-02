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
 * SC-CARD-006, SC-CARD-007, SC-CARD-033 (positions) — {@code POST /api/cards/{id}/move}. Liste « À
 * faire » (2201) : A=3001, B=3002, C=3003, D=3004, E=3005 (positions 0 à 4) ; 3001 est assignée à
 * Carla. Liste « En cours » (2202) : 28 cartes (3010 à 3037). Les accès (E27) sont dans {@code
 * MoveCardAccessIT}, les courses dans {@code PositionConcurrencyIT} et {@code CrossMoveDeadlockIT}.
 */
@Import(SqlCounter.class)
class MoveCardIT extends LotATestBase {
  private static final int TODO = T2Fixture.LIST_TODO;
  private static final int DOING = T2Fixture.LIST_FILTERS;
  private static final int A = 3001;
  private static final int B = 3002;
  private static final int C = 3003;
  private static final int D = 3004;
  private static final int E = 3005;

  private static void assertMoved(Response r, int card, int list, int position) {
    assertStatus(r, 200);
    JsonNode body = json(r);
    assertThat(body.size()).as("exactement {id, listId, position}").isEqualTo(3);
    assertThat(body.get("id").asInt()).isEqualTo(card);
    assertThat(body.get("listId").asInt()).isEqualTo(list);
    assertThat(body.get("position").asInt()).isEqualTo(position);
  }

  @Test
  @DisplayName(
      "SC-CARD-006 — A,B,C,D,E : déplacer B en position 3 → 200 {id, listId, position:3} ; ordre A,C,D,B,E, positions 0..4 ; ni activité ni notification")
  void movesWithinTheList() {
    long activities = T2Sql.activityTotal();
    long messages = T2Sql.outboxCount();

    assertMoved(t2.moveCard(owner(), B, TODO, 3), B, TODO, 3);

    assertThat(T2Sql.openCardIds(TODO)).containsExactly(A, C, D, B, E);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3, 4);
    assertThat(T2Sql.activityTotal()).as("aucune activité moved").isEqualTo(activities);
    assertThat(T2Sql.outboxCount()).as("aucune notification").isEqualTo(messages);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName("SC-CARD-006 — vers le haut : E en position 1 donne A,E,B,C,D")
  void movesUpWithinTheList() {
    assertMoved(t2.moveCard(owner(), E, TODO, 1), E, TODO, 1);

    assertThat(T2Sql.openCardIds(TODO)).containsExactly(A, E, B, C, D);
    assertThat(T2Sql.openPositionsContiguous(TODO)).isTrue();
  }

  @Test
  @DisplayName("SC-CARD-006 — position > n-1 ramenée à n-1 ; position négative ramenée à 0")
  void clampsWithinTheList() {
    assertMoved(t2.moveCard(owner(), B, TODO, 99), B, TODO, 4);
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(A, C, D, E, B);

    assertMoved(t2.moveCard(owner(), E, TODO, -7), E, TODO, 0);
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(E, A, C, D, B);
    assertThat(T2Sql.openPositionsContiguous(TODO)).isTrue();
  }

  @Test
  @DisplayName("SC-CARD-006 — même position : aucun changement, aucune écriture")
  void samePositionChangesNothing() {
    assertNoWrites(() -> assertMoved(t2.moveCard(owner(), C, TODO, 2), C, TODO, 2));
  }

  @Test
  @DisplayName("SC-CARD-006 — position et listId convertis comme (int) de PHP : \"3\" vaut 3")
  void convertsLikeAPhpInt() {
    assertMoved(
        t2.moveCard(owner(), B, "{\"listId\":\"" + TODO + "\",\"position\":\"3\"}"), B, TODO, 3);
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(A, C, D, B, E);
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — Bruno déplace A (assignée à Carla, position 0) vers « En cours » en position 0 : source resserrée, cible décalée, activité moved, notification card_moved à Carla")
  void movesToAnotherList() {
    Response r = t2.moveCard(admin(), A, DOING, 0);

    assertMoved(r, A, DOING, 0);
    assertThat(T2Sql.openCardIds(TODO)).containsExactly(B, C, D, E);
    assertThat(T2Sql.openPositions(TODO)).containsExactly(0, 1, 2, 3);
    List<Integer> expectedDoing = new java.util.ArrayList<>();
    expectedDoing.add(A);
    expectedDoing.addAll(T2Fixture.FILTER_CARDS);
    assertThat(T2Sql.openCardIds(DOING)).isEqualTo(expectedDoing);
    assertThat(T2Sql.openPositionsContiguous(DOING)).isTrue();
    assertThat(T2Sql.cardListId(A)).isEqualTo(DOING);

    Map<String, Object> moved = T2Sql.activities(A).getFirst();
    assertThat(moved.get("type")).isEqualTo("moved");
    assertThat(moved.get("actor_id")).isEqualTo(Fixture.BRUNO);
    assertThat(String.valueOf(moved.get("created_at"))).isEqualTo("2026-11-27T11:00");
    assertThat(T2Sql.activityData(((Number) moved.get("id")).intValue()))
        .isEqualTo("{\"from\":\"\\u00c0 faire\",\"to\":\"En cours\"}");

    List<JsonNode> notifications = T2Sql.outboxPayloadsFor("symfony-notifications");
    assertThat(notifications).hasSize(1);
    JsonNode n = notifications.getFirst();
    assertThat(n.get("type").asString()).isEqualTo("card_moved");
    assertThat(n.get("actorId").asInt()).isEqualTo(Fixture.BRUNO);
    assertThat(n.get("recipientIds")).hasSize(1);
    assertThat(n.get("recipientIds").get(0).asInt()).isEqualTo(Fixture.CARLA);
    assertThat(n.get("message").asString())
        .isEqualTo("Bruno Admin a déplacé « Carte T2-A » vers « En cours »");
    assertThat(n.get("cardId").asInt()).isEqualTo(A);
    assertThat(n.get("boardId").asInt()).isEqualTo(T2Fixture.BOARD);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — l'assigné qui déplace sa propre carte n'est jamais notifié ; une carte sans assigné non plus")
  void doesNotNotifyTheActor() {
    long messages = T2Sql.outboxCount();

    assertMoved(t2.moveCard(member(), A, DOING, 3), A, DOING, 3);
    assertMoved(t2.moveCard(owner(), B, DOING, 0), B, DOING, 0);

    assertThat(T2Sql.outboxCount())
        .as("Carla est l'acteur ; B n'a pas d'assigné")
        .isEqualTo(messages);
    assertThat(T2Sql.activityTypes(A).getFirst()).isEqualTo("moved");
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — position > n : fin de la liste cible (28) ; négative : 0 ; liste vide : toujours 0")
  void clampsInTheTargetList() {
    assertMoved(t2.moveCard(owner(), B, DOING, 99), B, DOING, 28);
    assertThat(T2Sql.openCardIds(DOING).getLast()).isEqualTo(B);

    assertMoved(t2.moveCard(owner(), C, DOING, -3), C, DOING, 0);
    assertThat(T2Sql.openCardIds(DOING).getFirst()).isEqualTo(C);

    assertMoved(t2.moveCard(owner(), D, T2Fixture.LIST_EMPTY, 5), D, T2Fixture.LIST_EMPTY, 0);
    assertThat(T2Sql.openPositionsContiguous(DOING)).isTrue();
    assertThat(T2Sql.openPositionsContiguous(TODO)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — liste cible archivée du même tableau : 400 Impossible de déplacer une carte vers une liste archivée., aucune écriture")
  void archivedTargetIsRefused() {
    assertNoWrites(() ->
        assertError(
            t2.moveCard(owner(), B, T2Fixture.LIST_ARCHIVED, 0),
            400,
            "Impossible de déplacer une carte vers une liste archivée."));
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — liste cible dans la corbeille (même tableau) : 404 Cet élément est dans la corbeille. ; inexistante ou listId absent : 404 Ressource introuvable.")
  void trashedOrMissingTargetIsNotFound() {
    assertNoWrites(() -> {
      assertError(
          t2.moveCard(owner(), B, T2Fixture.LIST_TRASHED, 0),
          404,
          "Cet élément est dans la corbeille.");
      assertError(t2.moveCard(owner(), B, 99_999, 0), 404, "Ressource introuvable.");
      assertError(t2.moveCard(owner(), B, "{\"position\":1}"), 404, "Ressource introuvable.");
      assertError(t2.moveCard(owner(), B, "abc", 0), 404, "Ressource introuvable.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — U13 : JSON invalide ou corps non objet → 400 JSON invalide., aucune écriture")
  void invalidJsonIsRefused() {
    assertNoWrites(() -> {
      assertError(t2.moveCard(owner(), B, "{"), 400, "JSON invalide.");
      assertError(t2.moveCard(owner(), B, "[1]"), 400, "JSON invalide.");
      assertError(t2.moveCard(owner(), B, "\"x\""), 400, "JSON invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-006 / 033 — au plus 2 UPDATE groupés de décalage : dans la liste ≤ 2 UPDATE de card, vers une autre liste ≤ 3, quelle que soit la taille des listes")
  void usesGroupedUpdates() {
    SqlCounter.reset();
    assertMoved(t2.moveCard(owner(), T2Fixture.F_TITLE_PAIEMENT, DOING, 27), 3010, DOING, 27);
    assertThat(LotAPositions.cardUpdates(SqlCounter.statements()))
        .as("28 cartes décalées par UPDATE groupé, pas une par une : %s", SqlCounter.statements())
        .isLessThanOrEqualTo(2);

    SqlCounter.reset();
    assertMoved(t2.moveCard(owner(), E, DOING, 0), E, DOING, 0);
    assertThat(LotAPositions.cardUpdates(SqlCounter.statements()))
        .as("source + cible + carte déplacée : %s", SqlCounter.statements())
        .isLessThanOrEqualTo(3);
    assertThat(T2Sql.openPositionsContiguous(DOING)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-CARD-033 — aucune reprise épuisée après des déplacements successifs (board_tx_retry_exhausted_total à 0)")
  void noRetryIsExhausted() {
    for (int i = 0; i < 10; i++) {
      assertStatus(t2.moveCard(owner(), B, i % 2 == 0 ? DOING : TODO, i % 3), 200);
    }
    assertThat(LotAPositions.retryExhausted(context)).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — la carte d'un autre membre se déplace aussi ; la position d'une carte archivée ou dans la corbeille n'est jamais touchée (V2)")
  void closedCardsKeepMinusOne() {
    assertMoved(t2.moveCard(member2(), B, DOING, 0), B, DOING, 0);

    assertThat(T2Sql.cardPosition(T2Fixture.CARD_ARCHIVED_1)).isEqualTo(-1);
    assertThat(T2Sql.cardPosition(T2Fixture.CARD_ARCHIVED_2)).isEqualTo(-1);
    assertThat(T2Sql.cardPosition(T2Fixture.CARD_TRASHED)).isEqualTo(-1);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — requête de déplacement par un jeton de l'émetteur Symfony et par identity : mêmes effets")
  void bothIssuersMoveCards() {
    assertMoved(t2.moveCard(member(), C, TODO, 0), C, TODO, 0);
    assertMoved(t2.moveCard(owner(), C, TODO, 2), C, TODO, 2);
    assertThat(T2Sql.openPositionsContiguous(TODO)).isTrue();
  }
}
