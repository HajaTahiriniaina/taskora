package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-036 (E27) — déplacement vers une liste d'un autre tableau ou inaccessible. Alice est
 * membre du tableau A (2101) ; L2 (2211) est une liste ouverte du tableau B (2102) dont elle n'est
 * pas membre, L3 (2212) une liste archivée de B, L4 (2205) une liste archivée de A. Contrat : L2 et
 * L3 → 404 {@code Ressource introuvable.} (statut, corps et en-têtes identiques à une liste
 * inexistante, que l'appelant soit membre de B ou non), L4 → 400 inchangé ; aucune écriture.
 */
class MoveCardAccessIT extends LotATestBase {
  private static final int CARD = T2Fixture.CARD_B;
  private static final int L2 = T2Fixture.LIST_B_OPEN;
  private static final int L3 = T2Fixture.LIST_B_ARCHIVED;
  private static final int L4 = T2Fixture.LIST_ARCHIVED;

  /** Témoin : la route existe et accepte un déplacement légitime (carte E, même place). */
  private void controlMoveWorks() {
    assertStatus(t2.moveCard(owner(), 3005, T2Fixture.LIST_TODO, 4), 200);
  }

  private Response moveTo(String token, int list) {
    return t2.moveCard(token, CARD, list, 0);
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — Alice déplace une carte de A vers L2 (autre tableau) : 404 Ressource introuvable., aucune écriture")
  void otherBoardOpenListIsNotFound() {
    controlMoveWorks();
    assertNoWrites(() -> assertError(moveTo(owner(), L2), 404, "Ressource introuvable."));
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — vers L3 (liste archivée d'un autre tableau) : 404 Ressource introuvable. (pas 400 « archivée »), aucune écriture")
  void otherBoardArchivedListIsNotFound() {
    controlMoveWorks();
    assertNoWrites(() -> assertError(moveTo(owner(), L3), 404, "Ressource introuvable."));
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — vers L4 (liste archivée du même tableau) : 400 Impossible de déplacer une carte vers une liste archivée. inchangé, aucune écriture")
  void sameBoardArchivedListStaysABadRequest() {
    assertNoWrites(() ->
        assertError(
            moveTo(owner(), L4), 400, "Impossible de déplacer une carte vers une liste archivée."));
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — L2 et L3 sont indiscernables d'une liste inexistante : même statut, même corps, mêmes en-têtes")
  void foreignListsAreIndistinguishableFromMissingOnes() {
    controlMoveWorks();
    Response missing = moveTo(owner(), 99_999);

    assertIndistinguishable(moveTo(owner(), L2), missing, "L2 ≡ inexistante");
    assertIndistinguishable(moveTo(owner(), L3), missing, "L3 ≡ inexistante");
    assertIndistinguishable(
        moveTo(owner(), 2147483647), missing, "identifiant maximal ≡ inexistante");
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — Alice membre des deux tableaux : la liste d'un autre tableau reste 404 Ressource introuvable. (E27 : que l'appelant en soit membre ou non), aucune écriture")
  void memberOfBothBoardsStillGetsNotFound() {
    controlMoveWorks();
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id)"
            + " VALUES ('member', 0, '2026-11-02 10:00:00', 2102, 1)");

    assertNoWrites(() -> {
      assertError(moveTo(owner(), L2), 404, "Ressource introuvable.");
      assertError(moveTo(owner(), L3), 404, "Ressource introuvable.");
    });
    assertThat(T2Sql.cardListId(CARD)).isEqualTo(T2Fixture.LIST_TODO);
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — la carte reste en place et les positions intactes après les trois refus")
  void theCardStaysWhereItWas() {
    controlMoveWorks();
    moveTo(owner(), L2);
    moveTo(owner(), L3);
    moveTo(owner(), L4);

    assertThat(T2Sql.cardListId(CARD)).isEqualTo(T2Fixture.LIST_TODO);
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_TODO)).isEqualTo(T2Fixture.TODO_OPEN);
    assertThat(T2Sql.openPositions(T2Fixture.LIST_TODO)).isEqualTo(List.of(0, 1, 2, 3, 4));
    assertThat(T2Sql.openCardIds(L2)).as("liste du tableau B intacte").containsExactly(3101, 3102);
  }

  @Test
  @DisplayName(
      "SC-CARD-036 — la carte d'un autre tableau elle-même est introuvable pour Alice ; le refus ne dépend pas de la liste cible")
  void foreignCardIsNotFoundWhateverTheTarget() {
    controlMoveWorks();
    assertNoWrites(() -> {
      assertError(
          t2.moveCard(owner(), T2Fixture.CARD_B_1, T2Fixture.LIST_TODO, 0),
          404,
          "Ressource introuvable.");
      assertError(t2.moveCard(owner(), T2Fixture.CARD_B_1, L2, 0), 404, "Ressource introuvable.");
    });
  }
}
