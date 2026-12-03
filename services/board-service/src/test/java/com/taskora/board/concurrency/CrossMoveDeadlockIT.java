package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-034 — déplacements croisés entre les listes A (« À faire », 2201) et B (« En cours »,
 * 2202) : deux cartes de A vont vers B pendant que deux cartes de B vont vers A, 50 fois, en
 * alternant les sens. Verrous {@code board_list} pris par ids croissants (B-ADR-4 §2) : toutes les
 * requêtes répondent 200, aucun interblocage visible, positions contiguës dans A et B.
 */
@Tag("concurrency")
class CrossMoveDeadlockIT extends LotATestBase {
  private static final int A = T2Fixture.LIST_TODO;
  private static final int B = T2Fixture.LIST_FILTERS;
  private static final int ITERATIONS = 50;

  private static final List<Integer> CARDS_OF_A = List.of(3002, 3003);
  private static final List<Integer> CARDS_OF_B = List.of(3010, 3011);

  private int move(int card, int to, int position) {
    return raw(
            "POST",
            owner(),
            T2Requests.Paths.moveCard(card),
            T2Requests.body("listId", to, "position", position))
        .status();
  }

  @Test
  @DisplayName(
      "SC-CARD-034 — A↔B × 50, 4 déplacements croisés simultanés par tour : 200 partout, positions contiguës, aucune reprise épuisée")
  void crossedMovesNeverFail() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);

    for (int i = 0; i < ITERATIONS; i++) {
      boolean aToB = i % 2 == 0;
      int toForA = aToB ? B : A;
      int toForB = aToB ? A : B;
      int position = i % 3;
      List<Integer> statuses =
          ConcurrentRequests.together(
              List.of(
                  () -> move(CARDS_OF_A.getFirst(), toForA, position),
                  () -> move(CARDS_OF_B.getFirst(), toForB, position),
                  () -> move(CARDS_OF_A.get(1), toForA, position + 1),
                  () -> move(CARDS_OF_B.get(1), toForB, position + 1)));

      assertThat(statuses).as("tour %d", i).containsOnly(200);
      assertThat(T2Sql.openPositionsContiguous(A))
          .as("tour %d : liste A %s", i, T2Sql.openPositions(A))
          .isTrue();
      assertThat(T2Sql.openPositionsContiguous(B))
          .as("tour %d : liste B %s", i, T2Sql.openPositions(B))
          .isTrue();
    }

    assertThat(T2Sql.openPositions(A)).hasSize(5);
    assertThat(T2Sql.openPositions(B)).hasSize(28);
    assertInvariantsExceptBigList();
    assertThat(LotAPositions.retryExhausted(context)).isEqualTo(exhaustedBefore);
  }

  @Test
  @DisplayName(
      "SC-CARD-034 — un seul aller-retour A↔B simultané (une carte de chaque côté) × 50 : 200 partout, contiguïté (cas le plus étroit)")
  void singleCrossedPairNeverFails() throws Exception {
    for (int i = 0; i < ITERATIONS; i++) {
      int toA = i % 2 == 0 ? B : A;
      int toB = i % 2 == 0 ? A : B;
      List<Integer> statuses =
          ConcurrentRequests.together(List.of(() -> move(3002, toA, 0), () -> move(3010, toB, 0)));

      assertThat(statuses).as("tour %d", i).containsOnly(200);
    }
    assertThat(T2Sql.openPositionsContiguous(A)).isTrue();
    assertThat(T2Sql.openPositionsContiguous(B)).isTrue();
    assertInvariantsExceptBigList();
  }
}
