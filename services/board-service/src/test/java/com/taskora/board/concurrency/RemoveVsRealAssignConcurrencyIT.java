package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-BOARD-033 (course réelle, B-ADR-4 point 3, V5) — le retrait d'un membre contre la VRAIE
 * assignation ({@code POST /api/cards/{id}/assignees}) : l'adhésion de l'assigné est lue {@code
 * LOCK IN SHARE MODE} dans la transaction d'assignation, le retrait la prend en exclusif. Remplace,
 * dans un nouveau test, l'assignation simulée en SQL de {@code RemoveVsAssignConcurrencyIT} (non
 * modifié). Sur 100 exécutions : jamais d'assigné non membre (V5), retrait toujours 204,
 * assignation 200 (puis nettoyée par le retrait) ou 400 « pas membre », jamais 5xx.
 */
@Tag("concurrency")
class RemoveVsRealAssignConcurrencyIT extends ApiTestBase {
  private static final int RUNS = 100;
  private static final String NOT_MEMBER = "Cet utilisateur n'est pas membre du tableau.";

  @Test
  @DisplayName(
      "SC-BOARD-033 — 100 courses retrait de Carla / vraie assignation de Carla : V5 vert, retrait 204, assignation 200 ou 400, jamais 5xx")
  void removeVersusRealAssign() throws Exception {
    int assigned = 0;
    int refused = 0;
    for (int run = 0; run < RUNS; run++) {
      BoardDatabase.loadReference();
      int card =
          402 + (run % 2); // 402 (Marc assigné) et 403 (sans assigné) : Carla n'y est pas assignée
      List<RawResponse> results =
          ConcurrentRequests.together(
              List.of(
                  () -> raw("DELETE", bruno(), "/api/boards/101/members/" + Fixture.CARLA, null),
                  () ->
                      raw(
                          "POST",
                          alice(),
                          "/api/cards/" + card + "/assignees",
                          "{\"userId\":" + Fixture.CARLA + "}")));
      RawResponse removal = results.getFirst();
      RawResponse assignment = results.get(1);
      assertThat(removal.status()).as("exécution %d : retrait", run).isEqualTo(204);
      assertThat(assignment.status())
          .as("exécution %d : assignation (corps %s)", run, assignment.body())
          .isIn(200, 400);
      if (assignment.status() == 400) {
        refused++;
        assertThat(json(assignment.body()).get("error").asString())
            .as("exécution %d : message", run)
            .isEqualTo(NOT_MEMBER);
      } else {
        assigned++;
      }
      assertThat(
              count(
                  "SELECT COUNT(*) FROM taskora.board_member WHERE board_id = 101 AND user_id = ?",
                  Fixture.CARLA))
          .as("exécution %d : Carla n'est plus membre", run)
          .isZero();
      assertThat(
              count(
                  "SELECT COUNT(*) FROM taskora.card_assignee ca JOIN taskora.card c ON c.id = ca.card_id"
                      + " LEFT JOIN taskora.board_member m ON m.board_id = c.board_id AND m.user_id = ca.user_id"
                      + " WHERE c.board_id = 101 AND m.id IS NULL"))
          .as("exécution %d : assigné non membre (V5)", run)
          .isZero();
      assertThat(
              count(
                  "SELECT COUNT(*) FROM taskora.card_assignee WHERE card_id = ? AND user_id = ?",
                  card,
                  Fixture.CARLA))
          .as("exécution %d : l'assignation de Carla ne survit pas à son retrait", run)
          .isZero();
    }
    assertThat(assigned + refused).isEqualTo(RUNS);
  }

  @Test
  @DisplayName(
      "SC-BOARD-033 — assigner un membre déjà retiré (séquence, sans course) : 400 « pas membre », aucune écriture")
  void assignAfterRemoval() {
    assertThat(raw("DELETE", bruno(), "/api/boards/101/members/" + Fixture.CARLA, null).status())
        .isEqualTo(204);
    long writes = count("SELECT COUNT(*) FROM taskora.card_assignee");
    RawResponse r =
        raw("POST", alice(), "/api/cards/403/assignees", "{\"userId\":" + Fixture.CARLA + "}");
    assertThat(r.status()).isEqualTo(400);
    assertThat(json(r.body()).get("error").asString()).isEqualTo(NOT_MEMBER);
    assertThat(count("SELECT COUNT(*) FROM taskora.card_assignee")).isEqualTo(writes);
  }
}
