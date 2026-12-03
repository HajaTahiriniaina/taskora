package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-LIST-012 (créations concurrentes) et SC-LIST-011 (réordonnancements concurrents) sur le
 * tableau T2 : verrou sur la ligne {@code board} (B-ADR-4 §2). Appels bruts, sans validation de
 * contrat, pour ne pas sérialiser les requêtes.
 */
@Tag("concurrency")
class ListConcurrencyIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;

  private List<Callable<Integer>> creations(int count) {
    List<Callable<Integer>> tasks = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      String body = T2Requests.body("title", "Parallèle " + i);
      tasks.add(() -> raw("POST", owner(), T2Requests.Paths.lists(BOARD), body).status());
    }
    return tasks;
  }

  @Test
  @DisplayName(
      "SC-LIST-012 — 10 créations parallèles : 10 × 201, positions distinctes et supérieures à toutes les positions existantes (8 à 17)")
  void tenParallelCreationsGetDistinctPositions() throws Exception {
    List<Integer> statuses = ConcurrentRequests.together(creations(10));

    assertThat(statuses).as("statuts").containsOnly(201).hasSize(10);
    Map<Integer, Integer> positions = T2Sql.listPositions(BOARD);
    assertThat(positions).hasSize(8 + 10);
    List<Integer> created = new ArrayList<>();
    positions.forEach((id, position) -> {
      if (id < T2Fixture.LIST_TODO || id > T2Fixture.LIST_TRASHED_2) {
        created.add(position);
      }
    });
    Collections.sort(created);
    assertThat(created)
        .as("positions des 10 listes créées")
        .containsExactly(8, 9, 10, 11, 12, 13, 14, 15, 16, 17);
    assertThat(LotAPositions.retryExhausted(context)).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-012 — 3 vagues de 10 créations : toujours 201 et aucune position en double parmi les créations")
  void repeatedWavesNeverDuplicatePositions() throws Exception {
    for (int wave = 0; wave < 3; wave++) {
      assertThat(ConcurrentRequests.together(creations(10))).containsOnly(201);
    }

    assertThat(T2Sql.listPositions(BOARD).values())
        .as("toutes les positions du tableau")
        .doesNotHaveDuplicates()
        .hasSize(8 + 30);
    assertThat(LotAPositions.retryExhausted(context)).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-011 — deux réordonnancements simultanés [C,A,B] et [B,C,A] : l'ordre final est l'un des deux, complet, sans doublon de position (20 répétitions)")
  void concurrentReordersLeaveOneCompleteOrder() throws Exception {
    // Listes ouvertes du tableau T2 : A=2201, B=2202, C=2203, D=2204 (D garde le bas des deux
    // ordres).
    List<Integer> first = List.of(2203, 2201, 2202, 2204);
    List<Integer> second = List.of(2202, 2203, 2201, 2204);
    String path = T2Requests.Paths.reorderLists(BOARD);

    for (int run = 0; run < 20; run++) {
      List<Integer> statuses =
          ConcurrentRequests.together(
              List.of(
                  () -> raw("POST", owner(), path, T2Requests.body("ids", first)).status(),
                  () -> raw("POST", admin(), path, T2Requests.body("ids", second)).status()));

      assertThat(statuses).as("exécution %d", run).containsOnly(200);
      List<Integer> finalOrder = T2Sql.openListIds(BOARD);
      assertThat(finalOrder).as("exécution %d : ordre complet", run).isIn(first, second);
      assertThat(
              T2Sql.openListIds(BOARD).stream()
                  .map(id -> T2Sql.listPositions(BOARD).get(id))
                  .toList())
          .as("exécution %d : positions 0..3 sans doublon", run)
          .containsExactly(0, 1, 2, 3);
    }
    assertThat(LotAPositions.retryExhausted(context)).isZero();
  }
}
