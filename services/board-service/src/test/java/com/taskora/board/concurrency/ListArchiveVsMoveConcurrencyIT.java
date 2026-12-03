package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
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
 * SC-LIST-013 — archiver (ou mettre à la corbeille) la liste « À faire » (2201, 5 cartes) pendant
 * qu'un autre membre y déplace la carte 3010 (liste « En cours »). Soit le déplacement passe avant
 * (la carte part avec la liste), soit il est refusé ensuite (400 {@code Impossible de déplacer une
 * carte vers une liste archivée.} ou 404 corbeille) ; jamais de carte orpheline ni de position en
 * double : V1 et V7 verts sur 100 exécutions.
 */
@Tag("concurrency")
class ListArchiveVsMoveConcurrencyIT extends LotATestBase {
  private static final int RUNS = 100;
  private static final int TARGET = T2Fixture.LIST_TODO;
  private static final int CARD = T2Fixture.F_TITLE_PAIEMENT;

  private static void reloadWorld() {
    BoardDatabase.loadReference();
    BoardDatabase.loadT2();
  }

  private void checkRun(
      int run, boolean archive, RawResponse move, RawResponse closing, int sourceBefore) {
    String what = "exécution %d (%s)".formatted(run, archive ? "archivage" : "corbeille");
    assertThat(closing.status())
        .as("%s : fermeture de la liste", what)
        .isEqualTo(archive ? 200 : 204);
    boolean moved = move.status() == 200;
    if (moved) {
      assertThat(T2Sql.cardListId(CARD)).as("%s : carte déplacée", what).isEqualTo(TARGET);
      assertThat(T2Sql.openCardIds(T2Fixture.LIST_FILTERS)).hasSize(sourceBefore - 1);
    } else if (archive) {
      assertThat(move.status())
          .as("%s : refus d'un déplacement vers une liste archivée", what)
          .isEqualTo(400);
      assertThat(json(move.body()).get("error").asString())
          .isEqualTo("Impossible de déplacer une carte vers une liste archivée.");
    } else {
      assertThat(move.status()).as("%s : refus, liste dans la corbeille", what).isEqualTo(404);
      assertThat(json(move.body()).get("error").asString())
          .isEqualTo("Cet élément est dans la corbeille.");
    }
    if (!moved) {
      assertThat(T2Sql.cardListId(CARD))
          .as("%s : carte restée", what)
          .isEqualTo(T2Fixture.LIST_FILTERS);
    }
    assertInvariantsExceptBigList();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.card c LEFT JOIN taskora.board_list l ON l.id = c.list_id"
                    + " WHERE l.id IS NULL"))
        .as("%s : aucune carte orpheline", what)
        .isZero();
    assertThat(T2Sql.openPositionsContiguous(TARGET))
        .as("%s : positions de la liste fermée", what)
        .isTrue();
    assertThat(T2Sql.openPositionsContiguous(T2Fixture.LIST_FILTERS))
        .as("%s : positions de la liste source", what)
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-LIST-013 — archivage de la liste pendant un déplacement vers elle : déplacement avant, ou 400 « liste archivée » ; V1 et V7 verts, 50 exécutions")
  void archiveVersusMove() throws Exception {
    runMany(true);
  }

  @Test
  @DisplayName(
      "SC-LIST-013 — corbeille de la liste pendant un déplacement vers elle : déplacement avant, ou 404 corbeille ; V1 et V7 verts, 50 exécutions")
  void trashVersusMove() throws Exception {
    runMany(false);
  }

  private void runMany(boolean archive) throws Exception {
    double exhausted = LotAPositions.retryExhausted(context);
    String movePath = T2Requests.Paths.moveCard(CARD);
    for (int run = 0; run < RUNS / 2; run++) {
      reloadWorld();
      int sourceBefore = T2Sql.openCardIds(T2Fixture.LIST_FILTERS).size();
      String body = T2Requests.body("listId", TARGET, "position", run % 7);
      List<RawResponse> results =
          ConcurrentRequests.together(
              List.of(
                  () -> raw("POST", member(), movePath, body),
                  () ->
                      archive
                          ? raw("POST", admin(), T2Requests.Paths.archiveList(TARGET), null)
                          : raw("DELETE", admin(), T2Requests.Paths.list(TARGET), null)));
      checkRun(run, archive, results.getFirst(), results.get(1), sourceBefore);
    }
    assertThat(LotAPositions.retryExhausted(context)).as("reprises épuisées").isEqualTo(exhausted);
  }
}
